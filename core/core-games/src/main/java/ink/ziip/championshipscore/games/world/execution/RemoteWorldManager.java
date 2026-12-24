package ink.ziip.championshipscore.games.world.execution;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.database.world.RemoteWorldStore;
import ink.ziip.championshipscore.core.game.manager.WorldSlotScheduler.Claim;
import ink.ziip.championshipscore.core.game.world.RemoteWorldLobby;
import ink.ziip.championshipscore.core.game.world.RemoteWorldRecovery;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.games.bingo.execution.BingoManifestFactory;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.world.bingo.RemoteBingoAdmission;
import ink.ziip.championshipscore.games.world.bingo.RemoteBingoRounds;
import ink.ziip.championshipscore.games.world.execution.control.WorldPlayerRoutes;
import ink.ziip.championshipscore.games.world.execution.control.WorldRecoveryActions;
import ink.ziip.championshipscore.games.world.execution.control.WorldStopService;
import ink.ziip.championshipscore.games.world.minehunt.RemoteMineHuntAdmission;
import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.redis.RedisMatchTransport;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.bingo.BingoStartRequest;
import ink.ziip.championshipscore.spi.game.world.MineHuntStartRequest;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldControl;
import ink.ziip.championshipscore.spi.game.world.WorldExecutionGateway;
import ink.ziip.championshipscore.spi.game.world.WorldExecutionMode;
import ink.ziip.championshipscore.spi.game.world.WorldStartRequest;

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
public final class RemoteWorldManager extends BaseManager
        implements RemoteWorldControl, WorldExecutionGateway<ChampionshipTeam> {
    private final Map<UUID, RemoteWorldMatch> matches = new ConcurrentHashMap<>();
    private final RemoteBingoRounds rounds = new RemoteBingoRounds(matches);

    private final PlatformScheduler scheduler;
    private final WorldRecoveryActions actions;
    private final WorldStopService stops;
    private final WorldPlayerRoutes players;
    private final RemoteBingoAdmission bingo;
    private final RemoteMineHuntAdmission hunt;
    private final boolean remoteHunt;
    private final RemoteWorldStore store;
    private RedisMatchTransport transport;
    private volatile RemoteWorldRecovery recovery;
    private PluginMessagePlayerRouter router;
    private RemoteWorldLobby lobby;
    private final String configuredWorkerId;
    private final String workerServer;
    private ScheduledTask heartbeatWatchdog;
    private final CompletableFuture<Void> initialActivation = new CompletableFuture<>();
    private volatile boolean ready;
    private volatile boolean shutdownStarted;

    public RemoteWorldManager(RuntimePlugin plugin) {
        super(plugin);
        this.scheduler = new PlatformScheduler(plugin);

        this.store = new RemoteWorldStore(plugin);
        this.configuredWorkerId = CCConfig.WORLD_WORKER_ID;
        this.workerServer = CCConfig.WORLD_WORKER_SERVER;
        remoteHunt = "REMOTE".equalsIgnoreCase(CCConfig.MINEHUNT_EXECUTION_MODE);
        actions =
                new WorldRecoveryActions(
                        plugin, matches, rounds, scheduler, store, () -> shutdownStarted);
        stops = new WorldStopService(plugin, matches, () -> transport, actions);
        players =
                new WorldPlayerRoutes(
                        plugin,
                        matches,
                        scheduler,
                        () -> router,
                        workerServer,
                        () -> shutdownStarted);
        bingo = new RemoteBingoAdmission(plugin, this, rounds, new BingoManifestFactory(plugin));
        hunt = new RemoteMineHuntAdmission(plugin, this);
    }

    @Override
    public WorldExecutionMode mode() {
        return WorldExecutionMode.REMOTE;
    }

    public CompletionStage<Void> whenInitialActivationComplete() {
        return initialActivation.minimalCompletionStage();
    }

    @Override
    public void load() {
        boolean remote =
                plugin.getGameManager().manager(GameModule.BINGO).remoteExecutionConfigured()
                        || remoteHunt;
        if (!Boolean.TRUE.equals(CCConfig.REDIS_ENABLED)) {
            initialActivation.complete(null);
            return;
        }
        if (shutdownStarted || recovery != null)
            throw new IllegalStateException("World transport already loaded");
        var generation = new RemoteWorldRecovery(plugin, store);
        recovery = generation;
        try {
            if (remote)
                router = new PluginMessagePlayerRouter(plugin, CCConfig.WORLD_PROXY_CHANNEL);
            plugin.getRedisManager()
                    .whenReady()
                    .thenCompose(
                            ignored -> {
                                if (!current(generation))
                                    return CompletableFuture.failedFuture(
                                            new java.util.concurrent.CancellationException());
                                return generation.start(
                                        remote ? configuredWorkerId : null, actions::consume);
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

    private void activate(RemoteWorldRecovery generation, boolean remote, Throwable failure) {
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
            lobby = new RemoteWorldLobby(plugin, generation, remote ? configuredWorkerId : null);
            heartbeatWatchdog = scheduler.runGlobalTimer(this::checkWorkerHeartbeats, 100L, 100L);
            if (remote) {
                transport = plugin.getRedisManager().matchTransport(configuredWorkerId);
                if (plugin.getGameManager().manager(GameModule.BINGO).remoteExecutionConfigured())
                    plugin.getGameManager()
                            .getWorldExecutionRouter()
                            .activateRemote(GameTypeEnum.Bingo, this);
                if (remoteHunt)
                    plugin.getGameManager()
                            .getWorldExecutionRouter()
                            .activateRemote(GameTypeEnum.MineHunt, this);
                ready = true;
                plugin.getLogger()
                        .info(
                                activationLog(
                                        MessageConfig.logText(
                                                "logs.transport.world.ready", configuredWorkerId)));
            } else {
                plugin.getLogger()
                        .info(activationLog(MessageConfig.logText("logs.transport.world.drain")));
            }
            initialActivation.complete(null);
        } catch (RuntimeException error) {
            initializationFailed(error);
        }
    }

    private String activationLog(String detail) {
        return LogText.formatModuleLog(
                "RemoteWorld", MessageConfig.logText("logs.transport.world.activation"), detail);
    }

    private void initializationFailed(Throwable failure) {
        try {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            activationLog(MessageConfig.logText("logs.transport.world.failed")),
                            failure);
            closeResources();
        } finally {
            initialActivation.completeExceptionally(failure);
        }
    }

    private boolean current(RemoteWorldRecovery generation) {
        return recovery == generation && !shutdownStarted && plugin.isEnabled();
    }

    public String workerId() {
        return configuredWorkerId;
    }

    public boolean slotAvailable(String slot) {
        return ready && recovery != null && recovery.available(configuredWorkerId, slot);
    }

    @Override
    public boolean canStart(WorldStartRequest<ChampionshipTeam> request) {
        if (request instanceof BingoStartRequest<ChampionshipTeam> game)
            return bingo.canStart(game);
        return request instanceof MineHuntStartRequest<?> && hunt.huntAvailable();
    }

    @Override
    public CompletionStage<Boolean> start(WorldStartRequest<ChampionshipTeam> request) {
        if (request instanceof BingoStartRequest<ChampionshipTeam> game) return bingo.start(game);
        if (request instanceof MineHuntStartRequest<ChampionshipTeam> game) return hunt.start(game);
        return CompletableFuture.completedFuture(false);
    }

    public CompletionStage<Boolean> admit(
            RemoteWorldSlot<?> instance,
            MatchManifest manifest,
            RemoteBingoRounds.Handoff previous) {
        if (!configuredWorkerId.equals(manifest.workerId())
                || !instance.matchId().equals(manifest.matchId())
                || !manifest.slotId().equalsIgnoreCase(instance.getGameTypeEnum().name())
                || instance.epoch() != manifest.epoch())
            throw new IllegalArgumentException("Mismatched world reservation");
        var match =
                new RemoteWorldMatch(
                        plugin,
                        manifest,
                        instance,
                        transport,
                        router,
                        workerServer,
                        previous,
                        actions::persistAppliedEvent);
        var slots = plugin.getGameManager().remoteWorlds().scheduler();
        var claim = Claim.from(manifest);
        if (!slots.reserve(
                claim,
                previous == null
                        ? null
                        : new Claim(claim.route(), previous.matchId(), previous.epoch())))
            throw new IllegalStateException("World slot occupied");
        match.resourcesReleasedFuture().thenRun(() -> slots.released(claim));
        var generation = recovery;
        return actions.open(match, manifest, () -> current(generation) && ready);
    }

    /** Configuration reload cancels gameplay. Already sealed results still finish their WAL. */
    public CompletionStage<Void> abortForReload() {
        rounds.clear();
        var owned = Set.copyOf(matches.values());
        for (var match : owned) {
            if (match.instance().isPostGamePending()) match.instance().completePostGame(false);
            actions.failMatchOnGlobal(match, "configuration-reload", null);
        }
        return CompletableFuture.allOf(
                owned.stream()
                        .map(RemoteWorldMatch::terminalFuture)
                        .toArray(CompletableFuture[]::new));
    }

    public CompletionStage<Boolean> stopMatch(UUID id, String reason, boolean settle) {
        return stops.stopMatch(id, reason, settle);
    }

    public CompletionStage<Void> awaitTestResources() {
        return stops.awaitTestResources();
    }

    public CompletionStage<Boolean> stopTestMatches() {
        return stops.stopTestMatches();
    }

    private void timeout(RemoteWorldMatch match, MatchState expected, String reason) {
        if (match.state() != expected) return;
        if (expected == MatchState.ROUTING)
            plugin.getLogger()
                    .warning(
                            "Remote world worker reported READY but required players did not"
                                    + " arrive; match="
                                    + match.manifest().matchId()
                                    + " worker="
                                    + configuredWorkerId
                                    + " proxyTarget="
                                    + workerServer
                                    + " pendingPlayers="
                                    + match.pendingArrivalPlayers()
                                    + "; check proxy routing, backend DNS and admission logs");
        actions.failMatch(match, reason, null);
    }

    private void checkWorkerHeartbeats() {
        if (recovery == null || shutdownStarted) return;
        if (!ready && recovery.outstandingWorkers().isEmpty()) {
            closeResources();
            return;
        }
        recovery.retry();
        long now = System.currentTimeMillis();
        long timeoutMillis = Math.max(1L, CCConfig.WORLD_HEARTBEAT_TIMEOUT_SECONDS) * 1000L;
        for (RemoteWorldMatch match : Set.copyOf(matches.values())) {
            String routingFailure =
                    match.routingFailure(now, CCConfig.WORLD_ARRIVAL_TIMEOUT_SECONDS * 1000L);
            if (match.releaseDue(now)) {
                actions.requestRelease(match, "release-retry");
            } else if (routingFailure != null) {
                timeout(match, match.state(), routingFailure);
            } else if (match.heartbeatExpired(now, timeoutMillis)) {
                actions.failMatch(match, "worker-heartbeat-timeout", null);
            }
        }
    }

    void retainEventRound(RemoteWorldSlot<?> instance) {
        rounds.hold(
                instance.getExecutionContext().ownerSessionId(),
                instance.getExecutionContext().roundNumber(),
                instance.matchId(),
                instance.epoch());
    }

    public void releaseEventMatch(RemoteWorldSlot<?> instance) {
        RemoteWorldMatch match = matches.get(instance.matchId());
        if (match == null
                || match.instance() != instance
                || !match.manifest().runMode().formalEvent()
                || match.state() != MatchState.FINISHED) return;
        actions.requestRelease(match, "event-completed");
    }

    public void releaseFinishedEventMatches() {
        rounds.clear();
        for (RemoteWorldMatch match : Set.copyOf(matches.values()))
            releaseEventMatch(match.instance());
    }

    public void routeReconnect(Player player, RemoteWorldSlot<?> instance) {
        players.routeReconnect(player, instance);
    }

    public void addSpectator(Player player, RemoteWorldSlot<?> instance) {
        players.addSpectator(player, instance);
    }

    public void removeSpectator(UUID id, RemoteWorldSlot<?> instance) {
        players.removeSpectator(id, instance);
    }

    public void removeDailyPlayers(RemoteWorldSlot<?> instance, Set<UUID> players) {
        RemoteWorldMatch match = matches.get(instance.matchId());
        if (match == null || players.isEmpty()) return;
        match.removeParticipants(players)
                .exceptionally(
                        failure -> {
                            actions.failMatch(match, "daily-removal-publish-failed", failure);
                            return false;
                        });
    }

    /** Returns true only after the worker has reported a heartbeat with no online participants. */
    public boolean allRemoteParticipantsOffline(@NotNull RemoteWorldSlot<?> instance) {
        RemoteWorldMatch match = matches.get(instance.matchId());
        return match != null && match.allRemoteParticipantsOffline();
    }

    /** Aborts a DAILY match after its complete roster exceeded Core's reconnect grace period. */
    public void abortDailyDisconnected(@NotNull RemoteWorldSlot<?> instance) {
        RemoteWorldMatch match = matches.get(instance.matchId());
        if (match == null || match.instance() != instance || match.state().terminal()) {
            plugin.getGameManager().remoteWorlds().abort(instance);
            return;
        }
        actions.failMatch(match, "daily-all-players-disconnected", null);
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
        plugin.getGameManager().getWorldExecutionRouter().activateLocal();
        try {
            for (var match : Set.copyOf(matches.values()))
                actions.failMatchOnGlobal(match, "core-shutdown", null);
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
