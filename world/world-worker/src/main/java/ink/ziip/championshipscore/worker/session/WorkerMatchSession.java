package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.worker.WorldWorkerPlugin;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.presentation.WorkerTeamProjection;
import ink.ziip.championshipscore.worker.routing.WorkerArrivals;
import ink.ziip.championshipscore.worker.routing.WorkerDeparture;
import ink.ziip.championshipscore.worker.routing.WorkerParticipantAccess;
import ink.ziip.championshipscore.worker.routing.WorkerPlayerRecovery;
import ink.ziip.championshipscore.worker.routing.WorkerReturnRouter;
import ink.ziip.championshipscore.worker.routing.WorkerTravel;
import ink.ziip.championshipscore.worker.runtime.WorkerGameRuntime;
import ink.ziip.championshipscore.worker.spectator.WorkerSpectators;
import ink.ziip.championshipscore.worker.storage.DurableEventOutbox;
import ink.ziip.championshipscore.worker.storage.WorkerMatchJournal;
import ink.ziip.championshipscore.worker.world.WorkerTeamScatterService;
import ink.ziip.championshipscore.worker.world.WorkerWorldController;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

/** One isolated match coordinator. It never reads Bukkit state while holding its state lock. */
public final class WorkerMatchSession {

    private final WorkerSessionAudience audience = new WorkerSessionAudience(this);
    private final WorkerSeats seats = new WorkerSeats(this);
    private final WorkerRoundLifecycle round = new WorkerRoundLifecycle(this);
    private final Plugin plugin;
    private final WorkerGameRuntime runtime;
    private WorkerMatchIndex index;
    private final java.util.function.Supplier<WorkerMatchSession> activeSession;
    final MovementAuthority movement;
    final WorkerConfig config;
    private final MatchManifest manifest;
    private final WorkerEvents events;
    final WorkerReturnRouter returnRouter;
    private final WorkerWorldController worlds;
    final WorkerTeamProjection teamProjection;
    private final WorkerDeparture departure;
    final PlatformScheduler scheduler;
    private final WorkerTravel travel;
    private final WorkerSpectators spectators;
    private final WorkerPlayerRecovery recovery;
    final WorkerTeamScatterService scatter;
    private final MatchStateMachine lifecycle = new MatchStateMachine();
    private final WorkerMatchClock clock;
    private final WorkerRoster participants;
    final Map<Integer, TeamSnapshot> teams;
    private final WorkerArrivals arrivals;
    private volatile boolean coreSettlement;
    private volatile boolean released;

    void attachIndex(WorkerMatchIndex index, Set<NamespacedKey> recipes) {
        this.index = index;
        runtime.recipes(recipes);
    }

    public WorkerGameRuntime runtime() {
        return runtime;
    }

    public boolean mayReturn(UUID id) {
        var owner = index == null ? null : index.player(id);
        return owner == null || owner == this;
    }

    public void releaseIndex() {
        if (index != null) index.release(this);
    }

    public Plugin plugin() {
        return plugin;
    }

    public boolean isCurrentRound() {
        var phase = state();
        return plugin.isEnabled()
                && !released
                && activeSession.get() == this
                && (phase == MatchState.COUNTDOWN || phase == MatchState.RUNNING);
    }

    public WorldMatchPresentation presentation() {
        return runtime.presentation();
    }

    WorkerDeparture departure() {
        return departure;
    }

    public WorkerTravel travel() {
        return travel;
    }

    public WorkerSpectators spectators() {
        return spectators;
    }

    public ServerTickClock gameTime() {
        return plugin instanceof WorldWorkerPlugin worker
                ? worker.gameTime()
                : ServerTickClock.SERVER;
    }

    public WorkerMatchClock clock() {
        return clock;
    }

    WorkerArrivals arrivals() {
        return arrivals;
    }

    WorkerMatchSession(
            Plugin plugin,
            MovementAuthority movement,
            WorkerConfig config,
            MatchManifest manifest,
            DurableEventOutbox events,
            WorkerReturnRouter returnRouter,
            WorkerWorldController worlds,
            java.util.function.Supplier<CompletionStage<Void>> worldReset,
            WorkerMatchJournal journal,
            java.util.function.Supplier<WorkerMatchSession> active) {
        this.plugin = plugin;
        activeSession = active;
        this.movement = movement;
        this.config = config;
        this.manifest = manifest;
        this.runtime = WorkerGameRuntime.create(manifest);
        spectators = new WorkerSpectators(this, plugin, runtime.controls());
        this.events = new WorkerEvents(manifest, events);
        this.returnRouter = returnRouter;
        this.worlds = worlds;
        teamProjection = new WorkerTeamProjection(plugin, manifest);
        this.departure =
                new WorkerDeparture(
                        this, plugin, config, returnRouter, events, worldReset, journal, active);
        this.scheduler = new PlatformScheduler(plugin);
        clock =
                new WorkerMatchClock(
                        this,
                        scheduler,
                        manifest,
                        manifest.clockPolicy()
                                        == ink.ziip.championshipscore.protocol.ClockPolicy.COUNTDOWN
                                ? gameTime()::nanos
                                : System::nanoTime);
        travel = new WorkerTravel(this, plugin, scheduler);
        this.scatter = new WorkerTeamScatterService(plugin);
        arrivals =
                new WorkerArrivals(
                        this, plugin, scheduler, teamProjection, () -> active.get() == this);
        recovery = new WorkerPlayerRecovery(this, plugin, scheduler, manifest, config, scatter);
        runtime.bind(this, config, movement, scheduler, scatter);
        this.teams = manifest.teamsById();
        participants = new WorkerRoster(manifest.participants());
    }

    void awaitCoreSettlement(boolean enabled) {
        coreSettlement = enabled && manifest.runMode().formalEvent();
    }

    public boolean showingResults() {
        return !released && state() == MatchState.FINISHED;
    }

    public boolean awaitingEventSettlement() {
        return coreSettlement && showingResults();
    }

    public boolean readyForReplacement() {
        return state().terminal() && departure.complete();
    }

    public void detachRoster() {
        synchronized (this) {
            released = true;
        }
        cleanup(
                travel::close,
                runtime::detach,
                this::reconcileVisibility,
                () -> teamProjection.clear(scheduler));
    }

    public void clearTeams(PlatformScheduler cleanup) {
        teamProjection.clear(cleanup);
    }

    public WorkerPlayerRecovery recovery() {
        return recovery;
    }

    public PlayerSnapshot participant(UUID id) {
        return participants.get(id);
    }

    public boolean current(PlayerSnapshot snapshot) {
        return !released && participants.current(snapshot);
    }

    public Player onlinePlayer(UUID id) {
        return plugin.getServer().getPlayer(id);
    }

    public boolean connected(Player player, PlayerSnapshot snapshot) {
        return current(snapshot) && player.isOnline() && onlinePlayer(snapshot.uuid()) == player;
    }

    public boolean placedInMatch(Player player, PlayerSnapshot role) {
        if (!arrivals.placed(player, role)) return false;
        var triad = worlds.triad();
        return triad != null && triad.contains(player.getWorld());
    }

    public boolean introducing() {
        return runtime.introducing();
    }

    public boolean roundPrepared() {
        return roundPrepared(state());
    }

    private boolean roundPrepared(MatchState state) {
        return state == MatchState.RUNNING
                || state == MatchState.FINISHED
                || state == MatchState.COUNTDOWN && runtime.placementReady();
    }

    void transitionTo(MatchState next) {
        lifecycle.transitionTo(next);
        audience.phaseChanged(next);
    }

    public UUID matchId() {
        return manifest.matchId();
    }

    public MatchManifest manifest() {
        return manifest;
    }

    public long epoch() {
        return manifest.epoch();
    }

    public MatchState state() {
        return lifecycle.state();
    }

    public boolean eventMode() {
        return manifest.runMode().eventLike();
    }

    public boolean dailyMode() {
        return manifest.runMode() == MatchRunMode.DAILY;
    }

    public boolean testRun() {
        return manifest.runMode().test();
    }

    public WorkerParticipantAccess access(UUID id) {
        var player = participants.get(id);
        var state = lifecycle.state();
        return new WorkerParticipantAccess(
                player == null ? null : player.role(),
                state,
                released,
                coreSettlement,
                roundPrepared(state));
    }

    public boolean owns(UUID id) {
        return access(id).owned();
    }

    public boolean isPlaying(UUID id) {
        return access(id).playing();
    }

    public boolean isRunningPlayer(UUID id) {
        return access(id).runningPlayer();
    }

    public boolean isSpectator(UUID id) {
        return access(id).spectator();
    }

    public boolean isManagedSpectator(UUID id) {
        WorkerParticipantAccess access = access(id);
        return access.spectator() || access.playing() && runtime.spectatorIntroduction();
    }

    boolean isProtectedParticipant(UUID id) {
        return access(id).protectedParticipant() || runtime.protectedPlayer(id);
    }

    boolean isEventWaitingPlayer(UUID id) {
        return access(id).waitingPlayer();
    }

    boolean isFinalCountdownPlayer(UUID id) {
        return access(id).countdownPlayer();
    }

    public synchronized boolean beginArrival(PlayerSnapshot snapshot) {
        if (!current(snapshot)) return false;
        if (state() == MatchState.READY) transitionTo(MatchState.ROUTING);
        return switch (state()) {
            case ROUTING, COUNTDOWN, RUNNING -> true;
            default -> false;
        };
    }

    public List<PlayerSnapshot> roster() {
        return participants.snapshot();
    }

    public boolean currentPreparationPlayer(
            java.util.function.BooleanSupplier current, Player player, PlayerSnapshot snapshot) {
        return current.getAsBoolean() && connected(player, snapshot);
    }

    boolean clearsInventoryOnDeath(UUID id) {
        return isRunningPlayer(id) && runtime.clearDrops();
    }

    void rememberRevocations(java.util.Set<UUID> ids) {
        if (index != null) index.revoke(ids);
    }

    boolean disconnectOnReturn(UUID id) {
        return participants.revoked(id);
    }

    public synchronized boolean currentTeammates(PlayerSnapshot source, PlayerSnapshot target) {
        return !released
                && lifecycle.state() == MatchState.RUNNING
                && plugin.isEnabled()
                && participants.teammates(source, target);
    }

    public synchronized boolean currentSpectator(PlayerSnapshot expected) {
        return plugin.isEnabled()
                && participants.current(expected)
                && expected.role() == ParticipantRole.SPECTATOR
                && owns(expected.uuid());
    }

    public synchronized Set<PlayerSnapshot> removeRoles(Set<UUID> ids, ParticipantRole role) {
        if (released) return Set.of();
        var removed = participants.remove(ids, role);
        if (index != null) removed.forEach(p -> index.removeSeat(p.uuid(), this));
        return removed;
    }

    public WorkerEvents events() {
        return events;
    }

    // A failed renderer or task must not strand the remainder of the roster.
    void cleanup(Runnable... steps) {
        try {
            ResourceCleanup.run(steps);
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.SEVERE, "Match cleanup failed for " + matchId(), failure);
        }
    }

    public void reconcileVisibility() {
        if (plugin instanceof WorldWorkerPlugin worker) worker.reconcilePlayerVisibility();
    }

    void portalDeparture(
            org.bukkit.entity.Entity entity, Location from, org.bukkit.World destination) {
        if (!released
                && state() == MatchState.RUNNING
                && activeSession.get() == this
                && index.world(from.getWorld().getUID()) == this
                && index.world(destination.getUID()) == this)
            runtime.portalDeparture(entity, from, destination);
    }

    public WorkerWorldController worlds() {
        return worlds;
    }

    public Location introductionLocation() {
        return worlds.introductionLocation(manifest);
    }

    public Location spectatorLocation() {
        return worlds.spectatorLocation(manifest);
    }

    boolean released() {
        return released;
    }

    boolean coreSettlement() {
        return coreSettlement;
    }

    boolean active() {
        return activeSession.get() == this;
    }

    WorkerRoster participants() {
        return participants;
    }

    public WorkerRoundLifecycle round() {
        return round;
    }

    public WorkerSessionAudience audience() {
        return audience;
    }

    public WorkerSeats seats() {
        return seats;
    }
}
