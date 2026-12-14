package ink.ziip.championshipscore.games.bingo.execution;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.database.bingo.RemoteBingoStore;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerRoute;
import ink.ziip.championshipscore.protocol.transport.DeliveryDisposition;
import ink.ziip.championshipscore.protocol.transport.MatchInboundMessage;
import ink.ziip.championshipscore.redis.RedisMatchTransport;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.bingo.BingoExecutionGateway;
import ink.ziip.championshipscore.spi.game.bingo.BingoExecutionMode;
import ink.ziip.championshipscore.spi.game.bingo.BingoStartRequest;
import ink.ziip.championshipscore.spi.game.bingo.RemoteBingoControl;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** One Core transport lifetime. A LOCAL server can still drain a previous remote reservation. */
public final class RemoteBingoManager extends BaseManager
        implements RemoteBingoControl, BingoExecutionGateway<ChampionshipTeam> {
    private final Map<UUID, RemoteBingoMatch> matches = new ConcurrentHashMap<>();
    private final RemoteBingoRounds rounds = new RemoteBingoRounds(matches);

    private final PlatformScheduler scheduler;
    private final BingoManifestFactory manifests;
    private final RemoteBingoStore store;
    private RedisMatchTransport transport;
    private volatile RemoteBingoRecovery recovery;
    private PluginMessagePlayerRouter router;
    private RemoteBingoLobby lobby;
    private final String configuredWorkerId;
    private final String workerServer;
    private ScheduledTask heartbeatWatchdog;
    private final CompletableFuture<Void> initialActivation = new CompletableFuture<>();
    private volatile boolean ready;
    private volatile boolean shutdownStarted;

    public RemoteBingoManager(RuntimePlugin plugin) {
        super(plugin);
        this.scheduler = new PlatformScheduler(plugin);
        this.manifests = new BingoManifestFactory(plugin);
        this.store = new RemoteBingoStore(plugin);
        this.configuredWorkerId = CCConfig.BINGO_WORKER_ID;
        this.workerServer = CCConfig.BINGO_WORKER_SERVER;
    }

    @Override
    public BingoExecutionMode mode() {
        return BingoExecutionMode.REMOTE;
    }

    public CompletionStage<Void> whenInitialActivationComplete() {
        return initialActivation.minimalCompletionStage();
    }

    @Override
    public void load() {
        boolean remote =
                plugin.getGameManager().manager(GameModule.BINGO).remoteExecutionConfigured();
        if (!Boolean.TRUE.equals(CCConfig.REDIS_ENABLED)) {
            initialActivation.complete(null);
            return;
        }
        if (shutdownStarted || recovery != null)
            throw new IllegalStateException("Bingo transport already loaded");
        var generation = new RemoteBingoRecovery(plugin, store);
        recovery = generation;
        try {
            if (remote)
                router = new PluginMessagePlayerRouter(plugin, CCConfig.BINGO_PROXY_CHANNEL);
            plugin.getRedisManager()
                    .whenReady()
                    .thenCompose(
                            ignored -> {
                                if (!current(generation))
                                    return CompletableFuture.failedFuture(
                                            new java.util.concurrent.CancellationException());
                                return generation.start(
                                        remote ? configuredWorkerId : null, this::consume);
                            })
                    .whenComplete(
                            (ignored, failure) -> {
                                if (!current(generation)) return;
                                try {
                                    scheduler.runGlobal(
                                            () -> activate(generation, remote, failure));
                                } catch (RuntimeException rejected) {
                                    initialActivation.completeExceptionally(rejected);
                                }
                            });
        } catch (RuntimeException failure) {
            initializationFailed(failure);
        }
    }

    private void activate(RemoteBingoRecovery generation, boolean remote, Throwable failure) {
        if (!current(generation)) return;
        if (failure != null) {
            initializationFailed(failure);
            return;
        }
        try {
            if (!remote && generation.outstandingWorkers().isEmpty()) {
                closeResources();
                initialActivation.complete(null);
                return;
            }
            lobby = new RemoteBingoLobby(plugin, generation, remote ? configuredWorkerId : null);
            heartbeatWatchdog = scheduler.runGlobalTimer(this::checkWorkerHeartbeats, 100L, 100L);
            if (remote) {
                transport = plugin.getRedisManager().matchTransport(configuredWorkerId);
                plugin.getGameManager().getBingoExecutionRouter().activateRemote(this);
                ready = true;
                plugin.getLogger()
                        .info(
                                activationLog(
                                        MessageConfig.codeText(
                                                "remote-bingo-manager.ready", configuredWorkerId)));
            } else {
                plugin.getLogger()
                        .info(activationLog(MessageConfig.codeText("remote-bingo-manager.drain")));
            }
            initialActivation.complete(null);
        } catch (RuntimeException error) {
            initializationFailed(error);
        }
    }

    private String activationLog(String detail) {
        return LogText.formatModuleLog(
                "RemoteBingo", MessageConfig.codeText("remote-bingo-manager.activation"), detail);
    }

    private void initializationFailed(Throwable failure) {
        try {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            activationLog(MessageConfig.codeText("remote-bingo-manager.failed")),
                            failure);
            closeResources();
        } finally {
            initialActivation.completeExceptionally(failure);
        }
    }

    private boolean current(RemoteBingoRecovery generation) {
        return recovery == generation && !shutdownStarted && plugin.isEnabled();
    }

    private boolean workerAvailable(BingoStartRequest<ChampionshipTeam> request) {
        if (recovery == null || !recovery.available(configuredWorkerId)) return false;
        var context =
                request.runMode() == ink.ziip.championshipscore.spi.game.GameRunMode.EVENT
                        ? plugin.getScheduleManager().formalRound(GameTypeEnum.Bingo)
                        : null;
        return rounds.permits(
                context == null ? null : context.ownerSessionId(),
                context == null ? 0 : context.roundNumber());
    }

    @Override
    public boolean canStart(BingoStartRequest<ChampionshipTeam> request) {
        if ((request.runMode() == ink.ziip.championshipscore.spi.game.GameRunMode.TEST
                        || request.runMode()
                                == ink.ziip.championshipscore.spi.game.GameRunMode.TEST_EVENT)
                && !Boolean.TRUE.equals(CCConfig.TEST_ENABLED)) return false;
        if (!ready || !plugin.getGameManager().manager(GameModule.BINGO).isTaskPoolReady())
            return false;
        return plugin.getGameManager().manager(GameModule.BINGO).getRemoteConfig(request.area())
                        != null
                && plugin.getPrepareSessionManager()
                        .canStart(GameTypeEnum.Bingo, request.area(), request.runMode())
                && workerAvailable(request)
                && plugin.getGameManager()
                        .remoteBingo()
                        .available(request.runMode(), request.showIntroduction(), teams(request));
    }

    @Override
    public CompletionStage<Boolean> start(BingoStartRequest<ChampionshipTeam> request) {
        if (!canStart(request)) return CompletableFuture.completedFuture(false);
        BingoConfig config =
                plugin.getGameManager().manager(GameModule.BINGO).getRemoteConfig(request.area());
        if (config == null) return CompletableFuture.completedFuture(false);

        UUID matchId = UUID.randomUUID();
        long epoch = 1L;
        RemoteBingoInstance instance =
                new RemoteBingoInstance(plugin, this, config, matchId, epoch);
        if (!plugin.getGameManager()
                .remoteBingo()
                .reserve(instance, request.runMode(), request.showIntroduction(), teams(request))) {
            instance.dispose();
            return CompletableFuture.completedFuture(false);
        }
        MatchManifest manifest;
        RemoteBingoMatch match;
        try {
            var previous =
                    instance.isFormalEventRun()
                            ? rounds.previous(
                                    instance.getExecutionContext().ownerSessionId(),
                                    instance.getExecutionContext().roundNumber())
                            : null;
            Set<UUID> spectators = plugin.getGameManager().remoteBingo().adoptSpectators(instance);
            manifest =
                    manifests.create(
                            matchId,
                            epoch,
                            configuredWorkerId,
                            config,
                            request.runMode(),
                            teams(request),
                            spectators,
                            request.showIntroduction(),
                            request.variant());
            match =
                    new RemoteBingoMatch(
                            plugin,
                            manifest,
                            instance,
                            transport,
                            router,
                            workerServer,
                            previous,
                            this::persistAppliedEvent);
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.SEVERE, "Unable to freeze remote Bingo manifest", failure);
            plugin.getGameManager().remoteBingo().abort(instance);
            return CompletableFuture.completedFuture(false);
        }
        // Register before the first asynchronous write. Withdrawals and shutdown see the
        // very same roster and cancellation barrier as READY and all subsequent events.
        matches.put(matchId, match);
        var generation = recovery;
        var saved =
                CompletableFuture.completedFuture(null)
                        .thenCompose(
                                ignored ->
                                        plugin.getDatabaseManager()
                                                .<Void>submit(
                                                        () -> {
                                                            store.create(manifest);

                                                            return null;
                                                        }));
        var opened =
                match.open(
                        saved,
                        () -> {
                            if (!current(generation) || !ready || matches.get(matchId) != match)
                                throw new java.util.concurrent.CancellationException(
                                        "Remote Bingo admission expired");
                            rounds.bindSuccessor(match);
                        });
        try {
            scheduler.runGlobalLater(
                    () -> {
                        var currentState = match.state();
                        if (currentState == MatchState.CREATED
                                || currentState == MatchState.PREPARING)
                            timeout(match, currentState, "ready-timeout");
                    },
                    CCConfig.BINGO_READY_TIMEOUT_SECONDS * 20L);
        } catch (RuntimeException failure) {
            failMatch(match, "ready-timeout-scheduling-failed", failure);
        }
        return opened.handle(
                (accepted, failure) -> {
                    if (failure != null) {
                        failMatch(match, "admission-failed", failure);
                        return false;
                    }
                    if (Boolean.TRUE.equals(accepted) && match.state() == MatchState.PREPARING)
                        updateState(match);
                    return Boolean.TRUE.equals(accepted);
                });
    }

    private java.util.List<ink.ziip.championshipscore.api.team.ChampionshipTeam> teams(
            BingoStartRequest<ChampionshipTeam> request) {
        return request.teams().isEmpty() ? plugin.getTeamManager().getTeamList() : request.teams();
    }

    /** Configuration reload cancels gameplay. Already sealed results still finish their WAL. */
    public CompletionStage<Void> abortForReload() {
        rounds.clear();
        var owned = Set.copyOf(matches.values());
        for (var match : owned) {
            if (match.instance().isPostGamePending()) match.instance().completePostGame(false);
            failMatchOnGlobal(match, "configuration-reload", null);
        }
        return CompletableFuture.allOf(
                owned.stream()
                        .map(RemoteBingoMatch::terminalFuture)
                        .toArray(CompletableFuture[]::new));
    }

    /**
     * Stops one UUID-selected match only. Running matches ask the worker to finish and publish its
     * authoritative result; pre-start reservations are aborted because no valid score exists yet.
     */
    public CompletionStage<Boolean> stopMatch(
            UUID matchId, String reason, boolean normalSettlement) {
        RemoteBingoMatch match = matches.get(matchId);
        if (match != null && match.manifest().runMode().test() && !normalSettlement) {
            failMatch(match, reason, null);
            return awaitTestRelease(match)
                    .thenApply(ignored -> true)
                    .exceptionally(failure -> false);
        }
        if (match == null || match.state().terminal())
            return CompletableFuture.completedFuture(false);
        if (normalSettlement) {
            if (match.state() != MatchState.RUNNING)
                return CompletableFuture.completedFuture(false);
            return requestNormalStop(match, reason);
        }

        failMatch(match, reason, null);
        return match.terminalFuture()
                .orTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                .thenApply(ignored -> true)
                .exceptionally(failure -> false);
    }

    private CompletionStage<Void> awaitTestRelease(RemoteBingoMatch match) {
        return match.resourcesReleasedFuture()
                .copy()
                .orTimeout(
                        Math.max(
                                120L,
                                (long) CCConfig.BINGO_READY_TIMEOUT_SECONDS
                                        + CCConfig.BINGO_ARRIVAL_TIMEOUT_SECONDS),
                        java.util.concurrent.TimeUnit.SECONDS);
    }

    /** Natural test rounds wait for backend release before starting the next round. */
    public CompletionStage<Void> awaitTestResources() {
        return CompletableFuture.allOf(
                matches.values().stream()
                        .filter(match -> match.manifest().runMode().test())
                        .map(match -> awaitTestRelease(match).toCompletableFuture())
                        .toArray(CompletableFuture[]::new));
    }

    /** Retain every round's ownership until all Worker release acknowledgements arrive. */
    public CompletionStage<Boolean> stopTestMatches() {
        var owned = matches.values().stream().filter(m -> m.manifest().runMode().test()).toList();
        owned.stream()
                .filter(match -> !match.resourcesReleased())
                .forEach(match -> failMatch(match, "test-session-stop", null));
        return CompletableFuture.allOf(
                        owned.stream()
                                .map(m -> awaitTestRelease(m).toCompletableFuture())
                                .toArray(CompletableFuture[]::new))
                .thenApply(
                        ignored -> {
                            for (var match : owned) {
                                matches.remove(match.manifest().matchId(), match);
                            }
                            return true;
                        });
    }

    private CompletionStage<Boolean> requestNormalStop(RemoteBingoMatch match, String reason) {
        if (transport == null) {
            failMatch(match, reason + "-normal-stop-transport-unavailable", null);
            return match.terminalFuture().handle((ignored, failure) -> false);
        }
        if (!match.markNormalStopRequested()) {
            return match.terminalFuture()
                    .handle(
                            (ignored, failure) ->
                                    failure == null && match.state() == MatchState.FINISHED);
        }
        return transport
                .publishCommand(match.forceEndCommand(reason))
                .handle(
                        (ignored, publishFailure) -> {
                            if (publishFailure != null)
                                failMatch(
                                        match,
                                        reason + "-normal-stop-publish-failed",
                                        publishFailure);
                            return publishFailure == null;
                        })
                .thenCompose(
                        accepted -> {
                            if (!accepted) return CompletableFuture.completedFuture(false);
                            if (match.manifest().runMode().test()) {
                                // TEST/TEST_EVENT ownership ends only after the Worker has
                                // cleaned entities, reset/reused its worlds and published
                                // RELEASED. A terminal FINISHED/ABORTED event alone is not
                                // sufficient, and a short terminal timeout must not abort
                                // the Core session while that release is still in flight.
                                return match.resourcesReleasedFuture()
                                        .copy()
                                        .orTimeout(
                                                Math.max(
                                                        120L,
                                                        (long) CCConfig.BINGO_READY_TIMEOUT_SECONDS
                                                                + CCConfig
                                                                        .BINGO_ARRIVAL_TIMEOUT_SECONDS),
                                                java.util.concurrent.TimeUnit.SECONDS)
                                        .handle(
                                                (ignored, releaseFailure) -> {
                                                    if (releaseFailure != null)
                                                        plugin.getLogger()
                                                                .log(
                                                                        Level.WARNING,
                                                                        "Remote Bingo test stop is"
                                                                            + " waiting for Worker"
                                                                            + " RELEASED match="
                                                                                + match.manifest()
                                                                                        .matchId(),
                                                                        releaseFailure);
                                                    return releaseFailure == null
                                                            && match.resourcesReleased();
                                                });
                            }
                            return match.terminalFuture()
                                    .orTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                                    .handle(
                                            (ignored, terminalFailure) -> {
                                                if (terminalFailure != null)
                                                    failMatch(
                                                            match,
                                                            reason
                                                                    + "-normal-stop-terminal-timeout",
                                                            terminalFailure);
                                                return terminalFailure == null
                                                        && match.state() == MatchState.FINISHED;
                                            });
                        });
    }

    private CompletionStage<DeliveryDisposition> consume(MatchInboundMessage.Event inbound) {
        MatchEvent event = inbound.event();
        RemoteBingoMatch match = matches.get(event.matchId());
        if (match == null || match.manifest().epoch() != event.epoch()) {
            return CompletableFuture.completedFuture(DeliveryDisposition.ACK);
        }
        if (!match.manifest().workerId().equals(inbound.workerId()))
            return CompletableFuture.completedFuture(DeliveryDisposition.DEAD_LETTER);
        if (match.failedCommit())
            return CompletableFuture.completedFuture(DeliveryDisposition.DEAD_LETTER);
        return match.apply(event)
                .handle(
                        (success, failure) -> {
                            if (failure == null)
                                return success
                                        ? DeliveryDisposition.ACK
                                        : DeliveryDisposition.RETRY;
                            if (!match.failedCommit() || shutdownStarted)
                                throw new java.util.concurrent.CompletionException(failure);
                            failMatch(match, "inbox-commit-rejected", failure);
                            return DeliveryDisposition.DEAD_LETTER;
                        });
    }

    private CompletionStage<Void> persistAppliedEvent(MatchEvent event, RemoteBingoMatch match) {
        return plugin.getDatabaseManager()
                .submit(
                        () -> {
                            store.recordProcessed(event, match.state());
                            return true;
                        })
                .thenAccept(
                        ignored -> {
                            if (matches.get(event.matchId()) != match) return;
                            if (event.type() == MatchEventType.RELEASED) {
                                match.confirmResourcesReleased();
                                rounds.released(match);
                                return;
                            }
                            if (shutdownStarted || !plugin.isEnabled()) return;
                            if (match.state() == MatchState.ABORTED
                                    && (event.type() == MatchEventType.PREPARE_FAILED
                                            || event.type() == MatchEventType.FAILED
                                            || event.type() == MatchEventType.ABORTED
                                            || event.type() == MatchEventType.FINISHED)) {
                                scheduler.runGlobal(
                                        () -> {
                                            if (event.type() == MatchEventType.FINISHED)
                                                requestRelease(match, "settlement-rejected");
                                            plugin.getGameManager()
                                                    .remoteBingo()
                                                    .abort(match.instance());
                                        });
                            }
                        });
    }

    private void timeout(RemoteBingoMatch match, MatchState expected, String reason) {
        if (match.state() != expected) return;
        if (expected == MatchState.ROUTING)
            plugin.getLogger()
                    .warning(
                            "Remote Bingo worker reported READY but required players did not"
                                    + " arrive; match="
                                    + match.manifest().matchId()
                                    + " worker="
                                    + configuredWorkerId
                                    + " proxyTarget="
                                    + workerServer
                                    + " pendingPlayers="
                                    + match.pendingArrivalPlayers()
                                    + "; check proxy routing, backend DNS and admission logs");
        failMatch(match, reason, null);
    }

    private void checkWorkerHeartbeats() {
        if (recovery == null || shutdownStarted) return;
        if (!ready && recovery.outstandingWorkers().isEmpty()) {
            closeResources();
            return;
        }
        recovery.retry();
        long now = System.currentTimeMillis();
        long timeoutMillis = Math.max(1L, CCConfig.BINGO_HEARTBEAT_TIMEOUT_SECONDS) * 1000L;
        for (RemoteBingoMatch match : Set.copyOf(matches.values())) {
            if (match.releaseDue(now)) {
                requestRelease(match, "release-retry");
            } else if (match.routingExpired(now, CCConfig.BINGO_ARRIVAL_TIMEOUT_SECONDS * 1000L)) {
                timeout(match, match.state(), "arrival-timeout");
            } else if (match.heartbeatExpired(now, timeoutMillis)) {
                failMatch(match, "worker-heartbeat-timeout", null);
            }
        }
    }

    private void failMatch(RemoteBingoMatch match, String reason, Throwable failure) {
        if (org.bukkit.Bukkit.isPrimaryThread()) {
            failMatchOnGlobal(match, reason, failure);
            return;
        }
        // onDisable drains the registrations directly. A late I/O callback must never
        // take over Bukkit cleanup from the server thread, even if scheduling is rejected.
        if (shutdownStarted || !plugin.isEnabled()) return;
        try {
            scheduler.runGlobal(() -> failMatchOnGlobal(match, reason, failure));
        } catch (RuntimeException schedulingFailure) {
            if (failure != null && failure != schedulingFailure)
                schedulingFailure.addSuppressed(failure);
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            "Cannot schedule Bingo cleanup for " + match.manifest().matchId(),
                            schedulingFailure);
        }
    }

    private void failMatchOnGlobal(RemoteBingoMatch match, String reason, Throwable failure) {
        if (matches.get(match.manifest().matchId()) != match || match.resourcesReleased()) return;
        if (match.state() == MatchState.SETTLING) return;
        if (match.state().terminal()) {
            requestRelease(match, reason);
            return;
        }
        if (match.cancelUnsent(() -> cancelUnsent(match.manifest()))) {
            match.resourcesReleasedFuture().thenRun(() -> rounds.released(match));
            plugin.getGameManager().remoteBingo().abort(match.instance());
            if (failure != null)
                plugin.getLogger()
                        .log(
                                Level.SEVERE,
                                "Unable to open Bingo reservation " + match.manifest().matchId(),
                                failure);
            return;
        }
        match.abortLocally();
        if (failure != null)
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            "Remote Bingo failed match="
                                    + match.manifest().matchId()
                                    + " reason="
                                    + reason,
                            failure);
        else
            plugin.getLogger()
                    .warning(
                            "Remote Bingo aborted match="
                                    + match.manifest().matchId()
                                    + " reason="
                                    + reason);
        requestRelease(match, reason);
        plugin.getGameManager().remoteBingo().abort(match.instance());
        CompletionStage<Void> stateUpdate =
                updateStateAsync(
                        match.manifest().matchId(), match.manifest().epoch(), MatchState.ABORTED);
        stateUpdate.exceptionally(
                databaseFailure -> {
                    plugin.getLogger()
                            .log(
                                    Level.SEVERE,
                                    "Unable to persist aborted remote Bingo",
                                    databaseFailure);
                    return null;
                });
    }

    private void updateState(RemoteBingoMatch match) {
        updateStateAsync(match.manifest().matchId(), match.manifest().epoch(), match.state())
                .exceptionally(
                        failure -> {
                            failMatch(match, "state-persistence-failed", failure);
                            return null;
                        });
    }

    private CompletionStage<Void> updateStateAsync(UUID matchId, long epoch, MatchState state) {
        return plugin.getDatabaseManager()
                .submit(
                        () -> {
                            store.updateState(matchId, epoch, state);

                            return null;
                        });
    }

    private CompletionStage<Void> cancelUnsent(MatchManifest manifest) {
        return plugin.getDatabaseManager()
                .submit(
                        () -> {
                            store.cancelUnsent(manifest.matchId(), manifest.epoch());
                            return null;
                        });
    }

    void retainEventRound(RemoteBingoInstance instance) {
        rounds.hold(
                instance.getExecutionContext().ownerSessionId(),
                instance.getExecutionContext().roundNumber(),
                instance.matchId(),
                instance.epoch());
    }

    public void releaseEventMatch(RemoteBingoInstance instance) {
        RemoteBingoMatch match = matches.get(instance.matchId());
        if (match == null
                || match.instance() != instance
                || !match.manifest().runMode().formalEvent()
                || match.state() != MatchState.FINISHED) return;
        requestRelease(match, "event-completed");
    }

    private void requestRelease(RemoteBingoMatch match, String reason) {
        if (!match.markAbortRequested()) return;
        match.publishAbort(reason)
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure != null)
                                plugin.getLogger()
                                        .log(
                                                Level.WARNING,
                                                "Unable to request Bingo release for "
                                                        + match.manifest().matchId(),
                                                failure);
                        });
    }

    public void releaseFinishedEventMatches() {
        rounds.clear();
        for (RemoteBingoMatch match : Set.copyOf(matches.values()))
            releaseEventMatch(match.instance());
    }

    public void routeReconnect(Player player, RemoteBingoInstance instance) {
        RemoteBingoMatch match = matches.get(instance.matchId());
        if (match == null
                || match.instance() != instance
                || !match.canReconnect()
                || router == null) {
            instance.recovery().clearForTransfer(player);
            return;
        }
        UUID id = player.getUniqueId();
        var role = match.roleOf(id);
        if (role == null) return;
        var admission =
                role == ParticipantRole.SPECTATOR
                        ? plugin.getGameManager()
                                .getSpectatorManager()
                                .captureExternalAdmission(id, instance)
                        : (java.util.function.BooleanSupplier)
                                () -> plugin.getGameManager().getBasePlayerArea(id) == instance;
        if (!match.state().terminal() && match.isDynamicSpectator(id)) {
            addSpectator(player, instance);
            return;
        }
        router.route(
                new PlayerRoute(
                        id,
                        match.manifest().matchId(),
                        match.manifest().epoch(),
                        workerServer,
                        role,
                        System.currentTimeMillis() + 120_000L),
                () ->
                        matches.get(instance.matchId()) == match
                                && match.canReconnect()
                                && match.roleOf(id) == role
                                && match.admittedForTransfer(id, role)
                                && admission.getAsBoolean());
    }

    public void addSpectator(Player player, RemoteBingoInstance instance) {
        RemoteBingoMatch match = matches.get(instance.matchId());
        if (match == null || match.instance() != instance || match.state().terminal()) {
            plugin.getGameManager()
                    .getSpectatorManager()
                    .routes()
                    .clear(player.getUniqueId(), instance);
            return;
        }
        double points =
                match.manifest().runMode().formalEvent()
                        ? plugin.getRankManager().getPlayerPoints(player.getUniqueId())
                        : 0D;
        UUID id = player.getUniqueId();
        var admission =
                plugin.getGameManager()
                        .getSpectatorManager()
                        .captureExternalAdmission(id, instance);
        match.addSpectator(
                        id,
                        player.getName(),
                        points,
                        () ->
                                plugin.getServer().getPlayer(id) == player
                                        && admission.getAsBoolean())
                .whenComplete(
                        (accepted, failure) -> {
                            if (Boolean.TRUE.equals(accepted)
                                    || shutdownStarted
                                    || !plugin.isEnabled()) return;
                            if (failure != null)
                                plugin.getLogger()
                                        .log(
                                                Level.WARNING,
                                                "Unable to add remote Bingo spectator",
                                                failure);
                            scheduler.runGlobal(
                                    () -> {
                                        if (matches.get(instance.matchId()) != match
                                                || !admission.getAsBoolean()
                                                || plugin.getServer().getPlayer(id) != player)
                                            return;
                                        plugin.getGameManager()
                                                .getSpectatorManager()
                                                .routes()
                                                .clear(id, instance);
                                        removeSpectator(id, instance);
                                    });
                        });
    }

    public void removeSpectator(UUID playerId, RemoteBingoInstance instance) {
        RemoteBingoMatch match = matches.get(instance.matchId());
        if (match == null || match.instance() != instance) return;
        match.removeSpectator(playerId)
                .exceptionally(
                        failure -> {
                            plugin.getLogger()
                                    .log(
                                            Level.WARNING,
                                            "Unable to remove remote Bingo spectator " + playerId,
                                            failure);
                            return false;
                        });
    }

    public void removeDailyPlayers(RemoteBingoInstance instance, Set<UUID> players) {
        RemoteBingoMatch match = matches.get(instance.matchId());
        if (match == null || players.isEmpty()) return;
        match.removeParticipants(players)
                .exceptionally(
                        failure -> {
                            failMatch(match, "daily-removal-publish-failed", failure);
                            return false;
                        });
    }

    /** Returns true only after the worker has reported a heartbeat with no online participants. */
    public boolean allRemoteParticipantsOffline(@NotNull RemoteBingoInstance instance) {
        RemoteBingoMatch match = matches.get(instance.matchId());
        return match != null && match.allRemoteParticipantsOffline();
    }

    /** Aborts a DAILY match after its complete roster exceeded Core's reconnect grace period. */
    public void abortDailyDisconnected(@NotNull RemoteBingoInstance instance) {
        RemoteBingoMatch match = matches.get(instance.matchId());
        if (match == null || match.instance() != instance || match.state().terminal()) {
            plugin.getGameManager().remoteBingo().abort(instance);
            return;
        }
        failMatch(match, "daily-all-players-disconnected", null);
    }

    public void withdrawLobby() {
        if (lobby != null) lobby.close();
        lobby = null;
    }

    /**
     * During server shutdown the lobby can no longer accept returning players. Persisted
     * reservations stay owned until the next Core reconciles the Worker's release.
     */
    @Override
    public void unload() {
        if (shutdownStarted) return;
        shutdownStarted = true;
        initialActivation.cancel(false);
        ready = false;
        withdrawLobby();
        rounds.clear();
        plugin.getGameManager().getBingoExecutionRouter().activateLocal();
        try {
            for (var match : Set.copyOf(matches.values()))
                failMatchOnGlobal(match, "core-shutdown", null);
        } finally {
            closeResources();
            matches.clear();
        }
    }

    private void closeResources() {
        if (heartbeatWatchdog != null) heartbeatWatchdog.cancel();
        heartbeatWatchdog = null;
        withdrawLobby();
        var generation = recovery;
        recovery = null;
        if (generation != null) generation.close();
        if (router != null) router.close();
        router = null;
        transport = null;
    }
}
