package ink.ziip.championshipscore.games.world.execution;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.world.RemoteWorldInbox.Delivery;
import ink.ziip.championshipscore.games.world.bingo.RemoteBingoRounds;
import ink.ziip.championshipscore.games.world.execution.control.WorldEventDelivery;
import ink.ziip.championshipscore.games.world.execution.control.WorldPreparation;
import ink.ziip.championshipscore.games.world.execution.control.WorldReleaseBarrier;
import ink.ziip.championshipscore.games.world.execution.control.WorldSettlement;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerRoute;
import ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher;
import ink.ziip.championshipscore.protocol.transport.PlayerRoutingGateway;
import ink.ziip.championshipscore.protocol.transport.RouteReceipt;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation;

import org.jetbrains.annotations.Nullable;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Core-side authoritative replay and lifecycle for one remote execution. */
public final class RemoteWorldMatch {
    /** Space out test bot connections without holding the ordered Worker event stream. */
    static final int TEST_ROUTE_BATCH_SIZE = 12;

    static final long TEST_ROUTE_BATCH_INTERVAL_TICKS = 4L;

    static int windowEnd(int start, int size, boolean test) {
        return test ? Math.min(size, start + TEST_ROUTE_BATCH_SIZE) : size;
    }

    private final RuntimePlugin plugin;
    private final MatchManifest manifest;
    private final RemoteWorldSlot<?> instance;
    private final RemoteBingoRounds.Handoff previousRound;
    private final MatchCommandPublisher commands;
    private final PlayerRoutingGateway router;
    private final String workerServer;
    private final WorldSettlement results;
    private final PlatformScheduler scheduler;
    private final MatchStateMachine lifecycle = new MatchStateMachine();
    private final RemoteWorldSeats seats;

    private final RemoteWorldSpectators spectators;

    private final CompletableFuture<Void> reservation = new CompletableFuture<>();
    private final CompletableFuture<Boolean> admission = new CompletableFuture<>();
    private final CompletableFuture<Void> terminal = new CompletableFuture<>();
    private final CompletableFuture<Void> resourcesReleased = new CompletableFuture<>();

    private final WorldReleaseBarrier release = new WorldReleaseBarrier(this);

    public synchronized void expectSuccessor(MatchManifest next) {
        release.expectSuccessor(next);
    }

    private boolean normalStopRequested;
    private CompletableFuture<Boolean> testStop;
    private final WorldEventDelivery events;

    RemoteWorldMatch(
            RuntimePlugin plugin,
            MatchManifest manifest,
            RemoteWorldSlot<?> instance,
            MatchCommandPublisher commands,
            PlayerRoutingGateway router,
            String workerServer,
            RemoteBingoRounds.Handoff previousRound,
            java.util.function.BiFunction<MatchEvent, RemoteWorldMatch, CompletionStage<Void>>
                    commit) {
        events =
                new WorldEventDelivery(
                        this,
                        release,
                        commit,
                        () -> scheduler(),
                        this::applyNext,
                        () -> plugin().isEnabled());
        this.previousRound = previousRound;
        this.plugin = plugin;
        this.manifest = manifest;
        seats = new RemoteWorldSeats(this);
        this.instance = instance;
        this.commands = commands;
        this.spectators =
                new RemoteWorldSpectators(
                        manifest,
                        command ->
                                this.commands.publishCommand(command.withSlot(manifest.slotId())));
        this.router = router;
        this.workerServer = workerServer;
        results =
                new WorldSettlement(
                        this,
                        plugin,
                        manifest,
                        instance,
                        lifecycle,
                        terminal,
                        spectators::close,
                        () -> scheduler());
        this.scheduler = new PlatformScheduler(plugin);
    }

    public RemoteBingoRounds.Handoff previousRound() {
        return previousRound;
    }

    public MatchManifest manifest() {
        return manifest;
    }

    public RemoteWorldSlot<?> instance() {
        return instance;
    }

    public synchronized MatchState state() {
        return lifecycle.state();
    }

    synchronized List<UUID> pendingArrivalPlayers() {
        return seats.pending();
    }

    public CompletableFuture<Void> terminalFuture() {
        return terminal.copy();
    }

    public CompletableFuture<Void> resourcesReleasedFuture() {
        return resourcesReleased.copy();
    }

    public boolean resourcesReleased() {
        return resourcesReleased.isDone() && !resourcesReleased.isCompletedExceptionally();
    }

    public synchronized boolean markAbortRequested() {
        return release.markAbortRequested();
    }

    public CompletionStage<Void> publishAbort(String reason) {
        return release.publishAbort(reason, commands);
    }

    public synchronized boolean releasing() {
        return release.releasing();
    }

    synchronized boolean releaseDue(long now) {
        return release.releaseDue(now, events.lastActivityMillis());
    }

    /** The reason this match can no longer leave routing, or null while it still may. */
    @Nullable
    synchronized String routingFailure(long now, long limit) {
        return state() == MatchState.READY || state() == MatchState.ROUTING
                ? seats.routingFailure(now, limit)
                : null;
    }

    /** True while the formal transfer gate will route this reconnected player itself. */
    public boolean claimReconnect(UUID id) {
        return seats.claimReconnect(id);
    }

    public void confirmResourcesReleased() {
        synchronized (this) {
            if (!release.acknowledged())
                throw new IllegalStateException("Worker release was not acknowledged");
        }
        resourcesReleased.complete(null);
    }

    /** One publication, release deadline and outcome, even for callers arriving after FINISHED. */
    public CompletionStage<Boolean> normalTestStop(
            java.util.function.Supplier<CompletionStage<Boolean>> request) {
        synchronized (this) {
            if (testStop != null) return testStop.copy();
            if (state() != MatchState.RUNNING) return CompletableFuture.completedFuture(false);
            testStop = new CompletableFuture<>();
        }
        try {
            request.get()
                    .whenComplete(
                            (result, error) -> {
                                if (error == null) testStop.complete(result);
                                else testStop.completeExceptionally(error);
                            });
        } catch (RuntimeException failure) {
            testStop.completeExceptionally(failure);
        }
        return testStop.copy();
    }

    public synchronized boolean markNormalStopRequested() {
        if (normalStopRequested) return false;
        normalStopRequested = true;
        return true;
    }

    public CompletionStage<Boolean> open(CompletionStage<Void> saved, Runnable validate) {
        return WorldPreparation.open(
                saved,
                validate,
                this,
                commands,
                scheduler,
                reservation,
                admission,
                plugin.getTestSessionManager(),
                this::formalBotGenerationForParticipant);
    }

    private long formalBotGenerationForParticipant(UUID playerId) {
        if (plugin == null || playerId == null) return 0L;
        var teams = plugin.getTeamManager();
        if (teams == null) return 0L;
        var team = teams.getTeamByPlayer(playerId);
        if (team == null) return 0L;
        long generation = plugin.formalBotSessionGeneration(playerId);
        if (team.isBotTeam()) {
            // Bots stay on the worker across multi-round Bingo/MineHunt matches, so Core's
            // online session map is empty from round 2 onward; team.isBotTeam() is authoritative.
            return generation > 0L ? generation : Math.max(1L, System.currentTimeMillis());
        }
        return teams.isTransientTeam(team) && generation > 0L ? generation : 0L;
    }

    public synchronized boolean markPreparing() {
        if (state() != MatchState.CREATED) return false;
        lifecycle.transitionTo(MatchState.PREPARING);
        return true;
    }

    /** Finish a reservation before PREPARE. A cancelled write cannot overtake its INSERT. */
    public synchronized boolean cancelUnsent(
            java.util.function.Supplier<CompletionStage<Void>> cancel) {
        if (state() != MatchState.CREATED) return false;
        release.cancelBeforePrepare();
        abort();
        reservation
                .thenCompose(ignored -> cancel.get())
                .whenComplete(
                        (ignored, failure) -> {
                            // No Worker command was issued. A lost database reply is reconciled on
                            // next load.
                            if (failure != null)
                                java.util.logging.Logger.getLogger(RemoteWorldMatch.class.getName())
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
    public CompletionStage<Boolean> apply(MatchEvent event) {
        return events.receive(event);
    }

    public boolean failedCommit() {
        return events.failedCommit();
    }

    private CompletionStage<Boolean> applyNext(Delivery delivery) {
        MatchEvent event = delivery.event();
        synchronized (this) {
            if (events.applying() != delivery || lifecycle.state().terminal())
                return delivery.result();
        }
        return switch (event.type()) {
            case READY -> seats.onReady(event);
            case PLAYER_ARRIVED -> seats.onPlayerArrived(event);
            case SPECTATOR_ADDED, SPECTATOR_REMOVED ->
                    completed(() -> spectators.acknowledge(event));
            case STARTED -> completed(this::markStarted);
            case TASK_COMPLETED -> completed(() -> results.applyCompletion(event));
            case FINISHED -> results.finish(event);
            case PREPARE_FAILED, FAILED, ABORTED -> completed(this::abort);
            case PLAYER_LEFT -> seats.onPlayerLeft(event);
            case HEARTBEAT -> completed(() -> events.applyHeartbeat(event));
            case RELEASED -> completed(() -> acknowledgeRelease(event));
        };
    }

    private synchronized boolean acknowledgeRelease(MatchEvent event) {
        return release.acknowledgeRelease(event);
    }

    RuntimePlugin plugin() {
        return plugin;
    }

    PlatformScheduler scheduler() {
        return scheduler;
    }

    PlayerRoutingGateway router() {
        return router;
    }

    MatchCommandPublisher commands() {
        return commands;
    }

    String workerServer() {
        return workerServer;
    }

    RemoteWorldSpectators spectators() {
        return spectators;
    }

    void markReady() {
        lifecycle.transitionTo(MatchState.READY);
        instance.markReady();
        admission.complete(true);
    }

    void markRouting() {
        lifecycle.transitionTo(MatchState.ROUTING);
    }

    void markCountdown() {
        lifecycle.transitionTo(MatchState.COUNTDOWN);
        instance.markCountdown();
    }

    public boolean admittedForTransfer(UUID id, ParticipantRole role) {
        return seats.admittedForTransfer(id, role);
    }

    private boolean markStarted() {
        synchronized (this) {
            if (lifecycle.state() != MatchState.COUNTDOWN) return false;
            lifecycle.transitionTo(MatchState.RUNNING);
            instance.markStarted();
            return true;
        }
    }

    private boolean abort() {
        Delivery delivery;
        CompletableFuture<Boolean> publication;
        synchronized (this) {
            if (!lifecycle.state().terminal()) lifecycle.transitionTo(MatchState.ABORTED);
            delivery = events.applying();
            publication = seats.detachPublication();
            spectators.close();
        }
        if (delivery != null) events.drain(delivery);
        if (publication != null) publication.complete(true);
        admission.complete(false);
        terminal.complete(null);
        return true;
    }

    public void abortLocally() {
        abort();
    }

    public MatchCommand abortCommand(String reason) {
        return RemoteWorldReservation.from(manifest)
                .abortCommand(reason, plugin.getTestSessionManager());
    }

    public MatchCommand forceEndCommand(String reason) {
        return MatchMessages.command(
                        manifest.matchId(),
                        manifest.epoch(),
                        MatchCommandType.FORCE_END,
                        Map.of("reason", reason),
                        Clock.systemUTC())
                .withSlot(manifest.slotId());
    }

    synchronized CompletionStage<Boolean> removeParticipants(Set<UUID> players) {
        seats.withdraw(players);
        return seats.flushRemovalsAndCommit();
    }

    public CompletionStage<Boolean> addSpectator(
            UUID playerId,
            String username,
            double points,
            java.util.function.BooleanSupplier current) {
        if (seats.active(playerId) || state().terminal() || state() == MatchState.SETTLING)
            return CompletableFuture.completedFuture(false);
        return spectators.add(
                playerId,
                username,
                points,
                active -> {
                    if (!current.getAsBoolean()) return CompletableFuture.completedFuture(false);
                    var route =
                            new PlayerRoute(
                                    playerId,
                                    manifest.matchId(),
                                    manifest.epoch(),
                                    workerServer,
                                    ParticipantRole.SPECTATOR,
                                    System.currentTimeMillis() + 120_000L);
                    return router.route(
                                    route, () -> active.getAsBoolean() && current.getAsBoolean())
                            .thenApply(RouteReceipt::accepted);
                });
    }

    public CompletionStage<Boolean> removeSpectator(UUID playerId) {
        return spectators.remove(playerId);
    }

    public synchronized boolean canReconnect() {
        if (releasing() || resourcesReleased()) return false;
        return switch (state()) {
            case READY, ROUTING, COUNTDOWN, RUNNING -> true;
            case FINISHED -> manifest.runMode().formalEvent();
            default -> false;
        };
    }

    public boolean isDynamicSpectator(UUID id) {
        return spectators.dynamic(id);
    }

    public ParticipantRole roleOf(UUID id) {
        if (seats.active(id)) return ParticipantRole.PLAYER;
        return spectators.spectator(id) ? ParticipantRole.SPECTATOR : null;
    }

    synchronized boolean heartbeatExpired(long now, long timeout) {
        return events.heartbeatExpired(now, timeout);
    }

    synchronized boolean allRemoteParticipantsOffline() {
        return events.allRemoteParticipantsOffline();
    }

    private static CompletionStage<Boolean> completed(java.util.function.BooleanSupplier action) {
        return CompletableFuture.completedFuture(action.getAsBoolean());
    }

    static String required(MatchEvent event, String key) {
        String value = event.attributes().get(key);
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("Missing event attribute " + key);
        return value;
    }
}
