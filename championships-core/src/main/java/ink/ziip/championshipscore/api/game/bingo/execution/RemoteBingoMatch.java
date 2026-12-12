package ink.ziip.championshipscore.api.game.bingo.execution;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.bingo.execution.RemoteBingoInbox.Delivery;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchMessages;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerRoute;
import ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher;
import ink.ziip.championshipscore.protocol.transport.PlayerRoutingGateway;
import ink.ziip.championshipscore.protocol.transport.RouteReceipt;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Core-side authoritative replay and lifecycle for one remote execution. */
final class RemoteBingoMatch {
    /** Space out test bot connections without holding the ordered Worker event stream. */
    private static final long TEST_ROUTE_DELAY_TICKS = 10L;

    private final ChampionshipsCore plugin;
    private final MatchManifest manifest;
    private final RemoteBingoInstance instance;
    private final RemoteBingoRounds.Handoff previousRound;
    private final MatchCommandPublisher commands;
    private final PlayerRoutingGateway router;
    private final String workerServer;
    private final RemoteBingoScoring scoring;
    private final PlatformScheduler scheduler;
    private final MatchStateMachine lifecycle = new MatchStateMachine();
    private final RemoteBingoSeats seats;
    private CompletableFuture<Boolean> publishing;
    private CompletionStage<Boolean> settlement;
    private final Set<UUID> addedSpectators = new HashSet<>();
    private final Set<UUID> removedSpectators = new HashSet<>();

    private final Map<UUID, SpectatorCommand> spectatorAddAcks = new ConcurrentHashMap<>();
    private final Map<UUID, SpectatorCommand> spectatorRemoveAcks = new ConcurrentHashMap<>();

    private final CompletableFuture<Void> reservation = new CompletableFuture<>();
    private final CompletableFuture<Boolean> admission = new CompletableFuture<>();
    private final CompletableFuture<Void> terminal = new CompletableFuture<>();
    private final CompletableFuture<Void> resourcesReleased = new CompletableFuture<>();
    private boolean cancelledBeforePrepare;
    private boolean abortRequested;
    private long lastReleaseRequest;
    private long routingSince;
    private MatchCommand pendingSpectatorLeave;
    private boolean releaseAcknowledged;
    private UUID successor;
    private long successorEpoch;

    synchronized void expectSuccessor(MatchManifest next) {
        successor = next.matchId();
        successorEpoch = next.epoch();
    }

    private boolean workerReadyObserved;
    private boolean admissionRejected;
    private boolean normalStopRequested;
    private final RemoteBingoInbox inbox = new RemoteBingoInbox();
    private final java.util.function.BiFunction<MatchEvent, RemoteBingoMatch, CompletionStage<Void>>
            commit;
    private long spectatorRevision;
    private long lastActivityMillis = System.currentTimeMillis();

    /** Latest worker heartbeat online count; -1 means no valid heartbeat has arrived yet. */
    private int remoteOnlineParticipantCount = -1;

    RemoteBingoMatch(
            ChampionshipsCore plugin,
            MatchManifest manifest,
            RemoteBingoInstance instance,
            MatchCommandPublisher commands,
            PlayerRoutingGateway router,
            String workerServer,
            RemoteBingoRounds.Handoff previousRound,
            java.util.function.BiFunction<MatchEvent, RemoteBingoMatch, CompletionStage<Void>>
                    commit) {
        this.commit = commit;
        this.previousRound = previousRound;
        this.plugin = plugin;
        this.manifest = manifest;
        seats = new RemoteBingoSeats(manifest);
        this.instance = instance;
        this.commands = commands;
        this.router = router;
        this.workerServer = workerServer;
        this.scoring = new RemoteBingoScoring(plugin, instance, manifest);
        this.scheduler = new PlatformScheduler(plugin);
    }

    RemoteBingoRounds.Handoff previousRound() {
        return previousRound;
    }

    MatchManifest manifest() {
        return manifest;
    }

    RemoteBingoInstance instance() {
        return instance;
    }

    synchronized MatchState state() {
        return lifecycle.state();
    }

    synchronized List<UUID> pendingArrivalPlayers() {
        return seats.pending();
    }

    CompletableFuture<Void> terminalFuture() {
        return terminal.copy();
    }

    CompletableFuture<Void> resourcesReleasedFuture() {
        return resourcesReleased;
    }

    boolean resourcesReleased() {
        return resourcesReleased.isDone() && !resourcesReleased.isCompletedExceptionally();
    }

    synchronized boolean markAbortRequested() {
        if (cancelledBeforePrepare || abortRequested || releaseAcknowledged || resourcesReleased())
            return false;
        abortRequested = true;
        lastReleaseRequest = System.currentTimeMillis();
        return true;
    }

    CompletionStage<Void> publishAbort(String reason) {
        CompletionStage<Void> sent;
        try {
            sent = commands.publishCommand(abortCommand(reason)).thenApply(receipt -> null);
        } catch (RuntimeException failure) {
            sent = CompletableFuture.failedFuture(failure);
        }
        return sent.whenComplete(
                (ignored, failure) -> {
                    synchronized (this) {
                        abortRequested = false;
                    }
                });
    }

    synchronized boolean releasing() {
        return lastReleaseRequest != 0 || releaseAcknowledged;
    }

    synchronized boolean releaseDue(long now) {
        if (cancelledBeforePrepare
                || abortRequested
                || releaseAcknowledged
                || resourcesReleased()
                || !state().terminal()) return false;
        if (lastReleaseRequest != 0) return now - lastReleaseRequest >= 15_000L;
        return (state() == MatchState.ABORTED || !manifest.runMode().formalEvent())
                && now - lastActivityMillis >= 20_000L;
    }

    synchronized boolean routingExpired(long now, long limit) {
        return (state() == MatchState.READY || state() == MatchState.ROUTING)
                && routingSince != 0
                && now - routingSince >= limit;
    }

    void confirmResourcesReleased() {
        synchronized (this) {
            if (!releaseAcknowledged)
                throw new IllegalStateException("Worker release was not acknowledged");
        }
        resourcesReleased.complete(null);
    }

    synchronized boolean markNormalStopRequested() {
        if (normalStopRequested) return false;
        normalStopRequested = true;
        return true;
    }

    /** The manifest alone grants no world access. PREPARE is the only ownership boundary. */
    CompletionStage<Boolean> open(CompletionStage<Void> saved, Runnable validate) {
        saved.whenComplete(
                (ignored, failure) -> {
                    if (failure == null) reservation.complete(null);
                    else reservation.completeExceptionally(failure);
                });
        reservation
                .thenCompose(
                        ignored -> {
                            if (state() != MatchState.CREATED)
                                throw new java.util.concurrent.CancellationException();
                            return commands.publishManifest(manifest);
                        })
                .thenCompose(
                        ignored ->
                                scheduler.supplyGlobal(
                                        () -> {
                                            if (state() != MatchState.CREATED)
                                                return CompletableFuture.completedFuture(false);
                                            validate.run();
                                            var attributes =
                                                    previousRound != null
                                                            ? previousRound.attributes()
                                                            : manifest.runMode().formalEvent()
                                                                    ? Map.of(
                                                                            "coreSettlement",
                                                                            "true")
                                                                    : Map.<String, String>of();
                                            var prepare =
                                                    MatchMessages.command(
                                                            manifest.matchId(),
                                                            manifest.epoch(),
                                                            MatchCommandType.PREPARE,
                                                            attributes,
                                                            Clock.systemUTC());
                                            if (!markPreparing())
                                                return CompletableFuture.completedFuture(false);
                                            return commands.publishCommand(prepare)
                                                    .thenApply(receipt -> true);
                                        }))
                .thenCompose(stage -> stage)
                .handle(
                        (started, failure) -> {
                            if (admission.isDone()) return CompletableFuture.completedFuture(false);
                            return scheduler.supplyGlobal(
                                    () ->
                                            failure == null
                                                    ? admission.complete(started)
                                                    : admission.completeExceptionally(failure));
                        })
                .thenCompose(stage -> stage)
                .exceptionally(failure -> admission.completeExceptionally(failure));
        return admission.minimalCompletionStage();
    }

    synchronized boolean markPreparing() {
        if (state() != MatchState.CREATED) return false;
        lifecycle.transitionTo(MatchState.PREPARING);
        return true;
    }

    /** Finish a reservation before PREPARE. A cancelled write cannot overtake its INSERT. */
    synchronized boolean cancelUnsent(java.util.function.Supplier<CompletionStage<Void>> cancel) {
        if (state() != MatchState.CREATED) return false;
        cancelledBeforePrepare = true;
        abort();
        reservation
                .thenCompose(ignored -> cancel.get())
                .whenComplete(
                        (ignored, failure) -> {
                            // No Worker command was issued. A lost database reply is reconciled on
                            // next load.
                            if (failure != null)
                                java.util.logging.Logger.getLogger(RemoteBingoMatch.class.getName())
                                        .log(
                                                java.util.logging.Level.WARNING,
                                                "Unconfirmed cancelled reservation "
                                                        + manifest.matchId(),
                                                failure);
                            resourcesReleased.complete(null);
                        });
        return true;
    }

    /**
     * Claim the next delivery before dispatch. A local stop can then drain that exact delivery even
     * if Bukkit cancels the queued task or its asynchronous continuation during shutdown.
     */
    CompletionStage<Boolean> apply(MatchEvent event) {
        return inbox.receive(event, this::dispatch);
    }

    boolean failedCommit() {
        return inbox.failedCommit();
    }

    private void dispatch(Delivery delivery) {
        var event = delivery.event();
        boolean terminal;
        synchronized (this) {
            if (inbox.applying() != delivery) return;
            if (event.type() == MatchEventType.READY) workerReadyObserved = true;
            if (event.type() == MatchEventType.PREPARE_FAILED)
                admissionRejected =
                        !workerReadyObserved
                                && !event.attributes().getOrDefault("reason", "").isBlank();
            terminal = lifecycle.state().terminal();
        }
        try {
            // Once terminal, only RELEASED has a remaining effect. Neither sequencing nor the
            // release barrier needs the Bukkit scheduler, which may already be disabled.
            if (terminal) drain(delivery);
            else
                scheduler
                        .supplyGlobal(() -> applyNext(delivery))
                        .thenCompose(stage -> stage)
                        .whenComplete((success, failure) -> complete(delivery, success, failure));
        } catch (RuntimeException failure) {
            complete(delivery, false, failure);
        }
    }

    private void drain(Delivery delivery) {
        boolean accepted;
        synchronized (this) {
            if (inbox.applying() != delivery) return;
            accepted =
                    delivery.event().type() != MatchEventType.RELEASED
                            || acknowledgeRelease(delivery.event());
        }
        complete(delivery, accepted, null);
    }

    private void complete(Delivery delivery, Boolean success, Throwable failure) {
        if (failure != null || !Boolean.TRUE.equals(success)) {
            inbox.reject(delivery, failure);
            return;
        }
        synchronized (this) {
            lastActivityMillis = System.currentTimeMillis();
        }
        inbox.persist(
                delivery,
                () -> commit.apply(delivery.event(), this),
                () -> plugin.isEnabled() && !resourcesReleased());
    }

    private CompletionStage<Boolean> applyNext(Delivery delivery) {
        MatchEvent event = delivery.event();
        synchronized (this) {
            if (inbox.applying() != delivery || lifecycle.state().terminal())
                return delivery.result();
        }
        return switch (event.type()) {
            case READY -> onReady(event);
            case PLAYER_ARRIVED -> onPlayerArrived(event);
            case SPECTATOR_ADDED -> completed(() -> acknowledgeSpectator(event, spectatorAddAcks));
            case SPECTATOR_REMOVED ->
                    completed(() -> acknowledgeSpectator(event, spectatorRemoveAcks));
            case STARTED -> completed(this::markStarted);
            case TASK_COMPLETED -> completed(() -> applyCompletion(event));
            case FINISHED -> finish(event);
            case PREPARE_FAILED, FAILED, ABORTED -> completed(this::abort);
            case PLAYER_LEFT -> onPlayerLeft(event);
            case HEARTBEAT -> completed(() -> applyHeartbeat(event));
            case RELEASED -> completed(() -> acknowledgeRelease(event));
        };
    }

    private synchronized boolean acknowledgeRelease(MatchEvent event) {
        String worlds = event.attributes().getOrDefault("worlds", "");
        boolean unclaimed = "unclaimed".equals(worlds) && admissionRejected && !workerReadyObserved;
        if (!state().terminal() || !MatchMessages.validRelease(event)) return false;
        if ("unclaimed".equals(worlds) && !unclaimed) return false;
        if ("handoff".equals(worlds)
                && (!manifest.runMode().formalEvent()
                        || state() != MatchState.FINISHED
                        || successor == null
                        || !successor.toString().equals(event.attributes().get("nextMatchId"))
                        || !Long.toString(successorEpoch)
                                .equals(event.attributes().get("nextEpoch")))) return false;
        releaseAcknowledged = true;
        return true;
    }

    private CompletionStage<Boolean> onReady(MatchEvent event) {
        synchronized (this) {
            if (lifecycle.state() != MatchState.ROUTING
                    && lifecycle.state() != MatchState.PREPARING
                    && lifecycle.state() != MatchState.READY) {
                return CompletableFuture.completedFuture(false);
            }
            String hash = event.attributes().get("configHash");
            if (!manifest.configHash().equals(hash)) {
                throw new IllegalStateException("Worker prepared a different Bingo config hash");
            }
            if (lifecycle.state() == MatchState.ROUTING) return flushRemovalsAndCommit();
            if (lifecycle.state() == MatchState.PREPARING) {
                routingSince = System.currentTimeMillis();
                lifecycle.transitionTo(MatchState.READY);
                instance.markReady();
                admission.complete(true);
            }
            String retained = event.attributes().getOrDefault("retainedPlayers", "");
            if (!retained.isBlank())
                for (String id : retained.split(",")) {
                    UUID uuid = UUID.fromString(id);
                    seats.retain(uuid);
                }
            lifecycle.transitionTo(MatchState.ROUTING);
        }
        var routes =
                manifest.participants().stream()
                        .filter(seats::route)
                        .filter(
                                player ->
                                        player.requiredAtStart()
                                                || plugin.getServer().getPlayer(player.uuid())
                                                        != null)
                        .map(
                                player ->
                                        new PlayerRoute(
                                                player.uuid(),
                                                manifest.matchId(),
                                                manifest.epoch(),
                                                workerServer,
                                                player.role(),
                                                routingSince + 120_000L))
                        .toList();
        dispatchRoutes(routes, 0);
        // Only PLAYER_ARRIVED satisfies a required seat. A proxy write may fail or never reply.
        return flushRemovalsAndCommit();
    }

    private void dispatchRoutes(List<PlayerRoute> routes, int start) {
        for (int i = start; i < routes.size(); i++) {
            var route = routes.get(i);
            if (state().terminal() || route.expiredAt(System.currentTimeMillis())) return;
            if (!routeCurrent(route)) continue;
            int next = i + 1;
            logTestRoute("dispatch", route, next, routes.size(), "");
            try {
                router.route(route, () -> routeCurrent(route))
                        .whenComplete(
                                (receipt, error) -> {
                                    if (error != null)
                                        logTestRoute(
                                                "route-failed",
                                                route,
                                                next,
                                                routes.size(),
                                                error.getClass().getSimpleName());
                                    else
                                        logTestRoute(
                                                "route-receipt",
                                                route,
                                                next,
                                                routes.size(),
                                                "accepted="
                                                        + receipt.accepted()
                                                        + " detail="
                                                        + receipt.detail());
                                });
            } catch (RuntimeException failure) {
                logTestRoute(
                        "route-failed",
                        route,
                        next,
                        routes.size(),
                        failure.getClass().getSimpleName());
            }
            if (manifest.runMode().test() && next < routes.size()) {
                scheduler.runGlobalLater(
                        () -> dispatchRoutes(routes, next), TEST_ROUTE_DELAY_TICKS);
                return;
            }
        }
    }

    private synchronized boolean routeCurrent(PlayerRoute route) {
        return !state().terminal()
                && state() != MatchState.SETTLING
                && !route.expiredAt(System.currentTimeMillis())
                && roleOf(route.playerId()) == route.role();
    }

    private CompletionStage<Boolean> onPlayerArrived(MatchEvent event) {
        UUID playerId;
        try {
            playerId = UUID.fromString(required(event, "playerId"));
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid PLAYER_ARRIVED event", invalid);
        }
        if (manifest.runMode().test()) {
            plugin.getLogger()
                    .info(
                            "TEST_ROUTE match="
                                    + manifest.matchId()
                                    + " epoch="
                                    + manifest.epoch()
                                    + " player="
                                    + playerId
                                    + " role="
                                    + event.attributes().getOrDefault("role", "unknown")
                                    + " stage=worker-arrived-event eventSeq="
                                    + event.seq()
                                    + " atMs="
                                    + System.currentTimeMillis());
        }
        synchronized (this) {
            var role = roleOf(playerId);
            // Delayed arrivals for retired seats are consumed without reviving the admission.
            String reported = event.attributes().get("role");
            if (role == null || !role.name().equals(reported))
                return CompletableFuture.completedFuture(
                        ParticipantRole.PLAYER.name().equals(reported) && seats.withdrawn(playerId)
                                || ParticipantRole.SPECTATOR.name().equals(reported)
                                        && removedSpectators.contains(playerId));
            if (lifecycle.state() != MatchState.ROUTING)
                return CompletableFuture.completedFuture(
                        lifecycle.state() == MatchState.COUNTDOWN
                                || lifecycle.state() == MatchState.RUNNING);
            if (role == ParticipantRole.PLAYER) seats.arrive(playerId);
        }
        return flushRemovalsAndCommit();
    }

    // Core and Worker share a serial command stream. XADD of every removal must complete
    // before START_COMMIT, and the Worker independently checks its live roster on receipt.
    private synchronized CompletionStage<Boolean> flushRemovalsAndCommit() {
        var state = lifecycle.state();
        if (state == MatchState.CREATED
                || state == MatchState.PREPARING
                || state == MatchState.READY
                || state.terminal()) return CompletableFuture.completedFuture(true);
        if (publishing != null) return publishing.minimalCompletionStage();
        var removal = seats.nextRemoval();
        if (removal == null && (state != MatchState.ROUTING || !seats.ready()))
            return CompletableFuture.completedFuture(true);
        var command =
                removal != null
                        ? removal
                        : MatchMessages.command(
                                manifest.matchId(),
                                manifest.epoch(),
                                MatchCommandType.START_COMMIT);
        var result = new CompletableFuture<Boolean>();
        publishing = result;
        try {
            commands.publishCommand(command)
                    .thenCompose(ignored -> scheduler.supplyGlobal(() -> commandPublished(removal)))
                    .thenCompose(stage -> stage)
                    .whenComplete(
                            (success, failure) -> {
                                synchronized (this) {
                                    if (publishing == result) publishing = null;
                                }
                                if (failure == null) result.complete(success);
                                else result.completeExceptionally(failure);
                            });
        } catch (RuntimeException failure) {
            publishing = null;
            result.completeExceptionally(failure);
        }
        return result.minimalCompletionStage();
    }

    /** Stage transitions refresh live scoreboards and must never run on the Redis I/O thread. */
    private synchronized CompletionStage<Boolean> commandPublished(MatchCommand removal) {
        if (lifecycle.state().terminal()) return CompletableFuture.completedFuture(true);
        if (removal != null) seats.published();
        else if (lifecycle.state() == MatchState.ROUTING) {
            lifecycle.transitionTo(MatchState.COUNTDOWN);
            instance.markCountdown();
        }
        publishing = null;
        return flushRemovalsAndCommit();
    }

    private void logTestRoute(
            String stage, PlayerRoute route, int sequence, int total, String detail) {
        if (!manifest.runMode().test()) return;
        plugin.getLogger()
                .info(
                        "TEST_ROUTE match="
                                + manifest.matchId()
                                + " epoch="
                                + manifest.epoch()
                                + " seq="
                                + sequence
                                + "/"
                                + total
                                + " player="
                                + route.playerId()
                                + " role="
                                + route.role()
                                + " target="
                                + route.serverName()
                                + " stage="
                                + stage
                                + (detail.isBlank() ? "" : " " + detail)
                                + " atMs="
                                + System.currentTimeMillis());
    }

    private CompletionStage<Boolean> onPlayerLeft(MatchEvent event) {
        if ("spectator-leave".equals(event.attributes().get("intent"))) {
            UUID id = UUID.fromString(required(event, "playerId"));
            synchronized (this) {
                if (roleOf(id) != ParticipantRole.SPECTATOR && !removedSpectators.contains(id))
                    return CompletableFuture.completedFuture(true);
                forgetSpectator(id);
            }

            plugin.getGameManager().getSpectatorManager().routes().clear(id, instance);
            // Clear Core ownership before the Worker returns the viewer. Waiting for its
            // SPECTATOR_REMOVED acknowledgement here would block the same ordered event stream.
            if (pendingSpectatorLeave == null) {
                pendingSpectatorLeave =
                        spectatorCommand(
                                manifest.matchId(),
                                manifest.epoch(),
                                MatchCommandType.REMOVE_SPECTATOR,
                                nextSpectatorRevision(),
                                Map.of("playerId", id.toString()));
            }
            return commands.publishCommand(pendingSpectatorLeave)
                    .thenApply(
                            ignored -> {
                                pendingSpectatorLeave = null;
                                return true;
                            });
        }
        if (!"voluntary".equals(event.attributes().get("intent")))
            return CompletableFuture.completedFuture(true);
        UUID playerId = UUID.fromString(required(event, "playerId"));
        // On redelivery the party may already be detached. Drain the saved command again.
        return removeParticipants(
                plugin.getDailyManager().leaveActiveFromRemote(instance, playerId));
    }

    private boolean markStarted() {
        synchronized (this) {
            if (lifecycle.state() != MatchState.COUNTDOWN) return false;
            lifecycle.transitionTo(MatchState.RUNNING);
            instance.markStarted();
            return true;
        }
    }

    private boolean applyCompletion(MatchEvent event) {
        synchronized (this) {
            if (lifecycle.state() != MatchState.RUNNING) return false;
        }
        scoring.complete(event);
        return true;
    }

    private synchronized CompletionStage<Boolean> finish(MatchEvent event) {
        if (state() != MatchState.RUNNING && state() != MatchState.SETTLING)
            return CompletableFuture.completedFuture(false);
        if (settlement == null) {
            lifecycle.transitionTo(MatchState.SETTLING);
            // Freeze and submit once. A failed continuation may be redelivered after WAL success.
            settlement =
                    CompletableFuture.completedFuture(null)
                            .thenCompose(
                                    ignored ->
                                            plugin.getRankManager()
                                                    .addPlayerPointsBatch(
                                                            scoring.seal(event),
                                                            instance.getExecutionContext()));
        }
        return settlement
                .handle(
                        (accepted, failure) ->
                                scheduler.supplyGlobal(
                                        () ->
                                                finishOnGlobal(
                                                        Boolean.TRUE.equals(accepted), failure)))
                .thenCompose(stage -> stage);
    }

    private boolean finishOnGlobal(boolean accepted, Throwable failure) {
        synchronized (this) {
            if (state() != MatchState.SETTLING) return false;
            lifecycle.transitionTo(accepted ? MatchState.FINISHED : MatchState.ABORTED);
            completeSpectatorAcks(false);
        }
        try {
            if (!accepted) {
                java.util.logging.Logger.getLogger(RemoteBingoMatch.class.getName())
                        .log(
                                java.util.logging.Level.SEVERE,
                                "Bingo settlement rejected for " + manifest.matchId(),
                                failure);
                return true;
            }
            scoring.recordDailyWinner();
            instance.completeFromRemote();
            return true;
        } finally {
            terminal.complete(null);
        }
    }

    private boolean abort() {
        Delivery delivery;
        CompletableFuture<Boolean> publication;
        synchronized (this) {
            if (!lifecycle.state().terminal()) lifecycle.transitionTo(MatchState.ABORTED);
            delivery = inbox.applying();
            publication = publishing;
            publishing = null;
            completeSpectatorAcks(false);
        }
        if (delivery != null) drain(delivery);
        if (publication != null) publication.complete(true);
        admission.complete(false);
        terminal.complete(null);
        return true;
    }

    void abortLocally() {
        abort();
    }

    private void completeSpectatorAcks(boolean value) {
        spectatorAddAcks.values().forEach(command -> command.acknowledged().complete(value));
        spectatorRemoveAcks.values().forEach(command -> command.acknowledged().complete(value));
        spectatorAddAcks.clear();
        spectatorRemoveAcks.clear();
    }

    MatchCommand abortCommand(String reason) {
        var attributes = new java.util.HashMap<String, String>();
        attributes.put("reason", reason);
        attributes.put("workerId", manifest.workerId());
        if (manifest.runMode().test()) {
            String bots =
                    manifest.participants().stream()
                            .filter(
                                    player ->
                                            plugin.getPlayerManager()
                                                            .isEphemeralTestIdentity(player.uuid())
                                                    && (plugin.getTestSessionManager() == null
                                                            || !plugin.getTestSessionManager()
                                                                    .hasUsableReconnectLease(
                                                                            player.username(),
                                                                            player.uuid())))
                            .map(player -> player.uuid().toString())
                            .collect(java.util.stream.Collectors.joining(","));
            attributes.put("disconnectPlayers", bots);
        }
        return MatchMessages.command(
                manifest.matchId(),
                manifest.epoch(),
                MatchCommandType.ABORT,
                attributes,
                Clock.systemUTC());
    }

    MatchCommand forceEndCommand(String reason) {
        return MatchMessages.command(
                manifest.matchId(),
                manifest.epoch(),
                MatchCommandType.FORCE_END,
                Map.of("reason", reason),
                Clock.systemUTC());
    }

    synchronized CompletionStage<Boolean> removeParticipants(Set<UUID> players) {
        seats.withdraw(players);
        return flushRemovalsAndCommit();
    }

    CompletionStage<Boolean> addSpectator(
            UUID playerId,
            String username,
            double points,
            java.util.function.BooleanSupplier current) {
        synchronized (this) {
            if (lifecycle.state().terminal()) return CompletableFuture.completedFuture(false);
            removedSpectators.remove(playerId);
            addedSpectators.add(playerId);
        }
        MatchCommand add =
                spectatorCommand(
                        manifest.matchId(),
                        manifest.epoch(),
                        MatchCommandType.ADD_SPECTATOR,
                        nextSpectatorRevision(),
                        Map.of(
                                "playerId",
                                playerId.toString(),
                                "username",
                                username,
                                "points",
                                Double.toString(points)));
        var pending = new SpectatorCommand(add.messageId(), new CompletableFuture<>());
        replaceSpectatorCommand(spectatorAddAcks, playerId, pending);
        return commands.publishCommand(add)
                .thenCompose(ignored -> pending.acknowledged().orTimeout(10, TimeUnit.SECONDS))
                .thenCompose(
                        accepted -> {
                            if (!accepted
                                    || spectatorAddAcks.get(playerId) != pending
                                    || roleOf(playerId) != ParticipantRole.SPECTATOR
                                    || !current.getAsBoolean())
                                return CompletableFuture.completedFuture(false);
                            return router.route(
                                            new PlayerRoute(
                                                    playerId,
                                                    manifest.matchId(),
                                                    manifest.epoch(),
                                                    workerServer,
                                                    ParticipantRole.SPECTATOR,
                                                    System.currentTimeMillis() + 120_000L),
                                            current)
                                    .thenApply(RouteReceipt::accepted);
                        })
                .whenComplete((ignored, failure) -> spectatorAddAcks.remove(playerId, pending));
    }

    CompletionStage<Boolean> removeSpectator(UUID playerId) {
        synchronized (this) {
            boolean frozenSpectator =
                    manifest.participants().stream()
                            .anyMatch(
                                    player ->
                                            player.uuid().equals(playerId)
                                                    && player.role() == ParticipantRole.SPECTATOR);
            if (!frozenSpectator && !addedSpectators.contains(playerId)) {
                return CompletableFuture.completedFuture(true);
            }
            forgetSpectator(playerId);
            if (lifecycle.state().terminal()) return CompletableFuture.completedFuture(true);
        }
        MatchCommand remove =
                spectatorCommand(
                        manifest.matchId(),
                        manifest.epoch(),
                        MatchCommandType.REMOVE_SPECTATOR,
                        nextSpectatorRevision(),
                        Map.of("playerId", playerId.toString()));
        var pending = new SpectatorCommand(remove.messageId(), new CompletableFuture<>());
        replaceSpectatorCommand(spectatorRemoveAcks, playerId, pending);
        return commands.publishCommand(remove)
                .thenCompose(ignored -> pending.acknowledged().orTimeout(10, TimeUnit.SECONDS))
                .whenComplete((ignored, failure) -> spectatorRemoveAcks.remove(playerId, pending));
    }

    private synchronized void forgetSpectator(UUID playerId) {
        removedSpectators.add(playerId);
        addedSpectators.remove(playerId);
        var superseded = spectatorAddAcks.remove(playerId);
        if (superseded != null) superseded.acknowledged().complete(false);
    }

    private synchronized long nextSpectatorRevision() {
        return ++spectatorRevision;
    }

    static MatchCommand spectatorCommand(
            UUID matchId,
            long epoch,
            MatchCommandType type,
            long revision,
            Map<String, String> attributes) {
        var request = new java.util.HashMap<>(attributes);
        request.put("revision", Long.toString(revision));
        return MatchMessages.command(matchId, epoch, type, request, Clock.systemUTC());
    }

    private static void replaceSpectatorCommand(
            Map<UUID, SpectatorCommand> commands, UUID playerId, SpectatorCommand command) {
        var previous = commands.put(playerId, command);
        if (previous != null) previous.acknowledged().complete(false);
    }

    static boolean acknowledgeSpectator(MatchEvent event, Map<UUID, SpectatorCommand> commands) {
        UUID playerId = UUID.fromString(required(event, "playerId"));
        SpectatorCommand current = commands.get(playerId);
        if (current != null && current.id().toString().equals(event.attributes().get("commandId")))
            current.acknowledged().complete(true);
        return true;
    }

    record SpectatorCommand(UUID id, CompletableFuture<Boolean> acknowledged) {}

    synchronized boolean isDynamicSpectator(UUID id) {
        return addedSpectators.contains(id);
    }

    synchronized ParticipantRole roleOf(UUID playerId) {
        if (addedSpectators.contains(playerId)) return ParticipantRole.SPECTATOR;
        if (removedSpectators.contains(playerId)) return null;
        ParticipantRole frozen =
                manifest.participants().stream()
                        .filter(player -> player.uuid().equals(playerId))
                        .map(player -> player.role())
                        .findFirst()
                        .orElse(null);
        if (frozen == ParticipantRole.PLAYER && !seats.active(playerId)) return null;
        return frozen;
    }

    synchronized boolean heartbeatExpired(long nowMillis, long timeoutMillis) {
        return (lifecycle.state() == MatchState.COUNTDOWN
                        || lifecycle.state() == MatchState.RUNNING)
                && nowMillis - lastActivityMillis > timeoutMillis;
    }

    synchronized boolean allRemoteParticipantsOffline() {
        return remoteOnlineParticipantCount == 0;
    }

    private synchronized boolean applyHeartbeat(MatchEvent event) {
        String online = event.attributes().get("online");
        if (online == null) return true;
        try {
            int count = Integer.parseInt(online);
            if (count >= 0) remoteOnlineParticipantCount = count;
        } catch (NumberFormatException ignored) {
            // Keep accepting the heartbeat for liveness even if an older worker omits a valid
            // count.
        }
        return true;
    }

    private static CompletionStage<Boolean> completed(java.util.function.BooleanSupplier action) {
        return CompletableFuture.completedFuture(action.getAsBoolean());
    }

    private static String required(MatchEvent event, String key) {
        String value = event.attributes().get(key);
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("Missing event attribute " + key);
        return value;
    }
}
