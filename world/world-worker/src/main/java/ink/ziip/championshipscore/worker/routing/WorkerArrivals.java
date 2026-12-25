package ink.ziip.championshipscore.worker.routing;

import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.presentation.WorkerTeamProjection;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;

/**
 * Initial arrivals and reconnects share one roster. Only an admitted connection can publish
 * readiness.
 */
public final class WorkerArrivals {

    private final WorkerMatchSession session;
    private final PlatformScheduler scheduler;
    private final Plugin plugin;
    private final WorkerTeamProjection teams;
    private final BooleanSupplier active;
    private final Map<UUID, Admission> admissions = new HashMap<>();
    private final Set<UUID> arrived = new HashSet<>();
    private Set<UUID> retained = Set.of();

    private record Admission(
            Player player, PlayerSnapshot role, CompletableFuture<Boolean> placement) {}

    public WorkerArrivals(
            WorkerMatchSession session,
            Plugin plugin,
            PlatformScheduler scheduler,
            WorkerTeamProjection teams,
            BooleanSupplier active) {
        this.session = session;
        this.scheduler = scheduler;
        this.plugin = plugin;
        this.teams = teams;
        this.active = active;
    }

    public void admitRetained(WorkerReturnRouter router) {
        for (PlayerSnapshot snapshot : session.roster()) {
            Player player = session.onlinePlayer(snapshot.uuid());
            if (player != null) admit(player, snapshot, router);
        }
    }

    public String retainOnlinePlayers() {
        Set<UUID> online = new HashSet<>();
        for (var snapshot : session.roster()) {
            if (snapshot.role() == ParticipantRole.PLAYER
                    && session.onlinePlayer(snapshot.uuid()) != null) online.add(snapshot.uuid());
        }
        synchronized (session) {
            retained = Set.copyOf(online);
        }
        return online.stream()
                .map(UUID::toString)
                .sorted()
                .collect(java.util.stream.Collectors.joining(","));
    }

    public boolean placed(Player player, PlayerSnapshot role) {
        synchronized (session) {
            var current = admissions.get(role.uuid());
            return current != null
                    && current.player() == player
                    && current.role() == role
                    && current.placement().state() == java.util.concurrent.Future.State.SUCCESS
                    && Boolean.TRUE.equals(current.placement().resultNow());
        }
    }

    public boolean ready() {
        synchronized (session) {
            boolean hasPlayers = false;
            for (var player : session.roster()) {
                if (player.role() != ParticipantRole.PLAYER) continue;
                hasPlayers = true;
                if (session.runtime().requiredArrival(player, retained.contains(player.uuid()))
                        && (!arrived.contains(player.uuid())
                                || session.runtime().closedRoster() && !live(player))) return false;
            }
            return hasPlayers;
        }
    }

    private boolean live(PlayerSnapshot role) {
        var admission = admissions.get(role.uuid());
        return admission != null && placed(admission.player(), role) && owned(admission);
    }

    public void forget(UUID id) {
        synchronized (session) {
            arrived.remove(id);
            invalidate(id);
        }
    }

    public void disconnected(Player player) {
        synchronized (session) {
            UUID id = player.getUniqueId();
            var admission = admissions.get(id);
            if (admission != null && admission.player() == player) invalidate(id);
        }
    }

    private void invalidate(UUID id) {
        var admission = admissions.remove(id);
        if (admission != null) admission.placement().complete(false);
    }

    public void admit(Player player, PlayerSnapshot snapshot, WorkerReturnRouter router) {
        var placement = begin(player, snapshot, router);
        if (placement == null) return;
        scheduler
                .supplyEntity(player, () -> placement.isDone() ? null : enter(player, snapshot))
                .thenCompose(
                        result ->
                                result == null ? CompletableFuture.completedFuture(false) : result)
                .whenComplete(
                        (success, failure) -> {
                            if (failure == null) placement.complete(Boolean.TRUE.equals(success));
                            else placement.completeExceptionally(failure);
                        });
    }

    /**
     * The join listener and the post-READY roster scan can see the same connection. Claim its
     * placement once, including when the other path has already arranged a return to Core.
     */
    CompletableFuture<Boolean> begin(
            Player player, PlayerSnapshot snapshot, WorkerReturnRouter router) {
        if (snapshot == null || !snapshot.uuid().equals(player.getUniqueId())) return null;
        var id = snapshot.uuid();
        var placement = new CompletableFuture<Boolean>();
        var admission = new Admission(player, snapshot, placement);
        synchronized (session) {
            if (!owned(admission)) return null;
            // The roster scan after READY picks up players who connected while preparing.
            if (session.state() == MatchState.CREATED || session.state() == MatchState.PREPARING)
                return null;
            var previous = admissions.get(id);
            if (previous != null && previous.player() == player && previous.role() == snapshot)
                return null;
            invalidate(id);
            admissions.put(id, admission);
            router.cancel(id);
        }
        // Only the winning placement may record an arrival. Redis publication is independent
        // of this deadline, and a late teleport cannot complete an expired placement again.
        if (session.testRun()) placement.orTimeout(10L, TimeUnit.SECONDS);
        placement
                .handle(
                        (success, failure) -> {
                            if (Boolean.TRUE.equals(success)) record(admission);
                            else if (current(admission)) {
                                if (failure != null)
                                    plugin.getLogger()
                                            .log(
                                                    Level.WARNING,
                                                    "Unable to admit Bingo player " + id,
                                                    failure);
                                router.request(id, () -> current(admission));
                            }
                            return null;
                        })
                .exceptionally(
                        failure -> {
                            plugin.getLogger()
                                    .log(
                                            Level.SEVERE,
                                            "Unable to complete Bingo admission " + id,
                                            failure);
                            return null;
                        });
        return placement;
    }

    private boolean owned(Admission admission) {
        var snapshot = admission.role();
        return plugin.isEnabled()
                && active.getAsBoolean()
                && session.current(snapshot)
                && session.owns(snapshot.uuid())
                && plugin.getServer().getPlayer(snapshot.uuid()) == admission.player();
    }

    private boolean current(Admission admission) {
        synchronized (session) {
            return admissions.get(admission.role().uuid()) == admission && owned(admission);
        }
    }

    private CompletionStage<Boolean> enter(Player player, PlayerSnapshot snapshot) {
        if (!session.connected(player, snapshot)) return CompletableFuture.completedFuture(false);
        synchronized (session) {
            if (!active.getAsBoolean() || !plugin.isEnabled() || !session.current(snapshot))
                return CompletableFuture.completedFuture(false);
            teams.connected(player, snapshot);
        }
        if (PlayerStateService.needsRespawn(player))
            return CompletableFuture.completedFuture(false);
        PlayerStateService.markMatchState(player);
        session.runtime().ready(player, snapshot);
        if (snapshot.role() != ParticipantRole.SPECTATOR) player.setCanPickupItems(true);
        if (session.showingResults()) {
            session.recovery().waiting(player, snapshot);
            return CompletableFuture.completedFuture(session.showingResults());
        }
        boolean returning;
        synchronized (session) {
            if (!session.beginArrival(snapshot)) return CompletableFuture.completedFuture(false);
            returning =
                    arrived.contains(snapshot.uuid())
                            || session.recovery().returning(snapshot.uuid());
        }
        trace(snapshot, "join-admission state=" + session.state() + " returning=" + returning);
        boolean spectator = snapshot.role() == ParticipantRole.SPECTATOR;
        if (returning || (session.roundPrepared() && !spectator))
            return session.recovery().restore(player, snapshot);

        boolean introducing = session.state() == MatchState.COUNTDOWN && session.introducing();
        if (spectator && !introducing) {
            session.spectators().applySpectatorState(player);
            if (!SpectatorStateService.isSpectatorMode(player.getGameMode()))
                return CompletableFuture.completedFuture(false);
        }
        if (!spectator) {
            // Native respawn consults this saved pointer before choosing the primary world.
            // A new survival admission never inherits a previous generation's bed or anchor.
            session.runtime().firstArrival(player);
            PlayerStateService.resetVitals(player);
            session.audience().showSidebar(player, snapshot);
            player.getInventory().clear();
        }
        var destination =
                introducing ? session.introductionLocation() : session.spectatorLocation();
        if (destination == null) return CompletableFuture.completedFuture(false);
        if (spectator && !introducing)
            return session.travel().teleportSpectator(player, destination, null);
        var placement =
                !spectator
                                && !introducing
                                && (session.runtime().survivalRecovery()
                                        || session.manifest().runtimeRules().spectatorSpawn()
                                                == null)
                        ? stageOnSurface(player, snapshot, destination)
                        : SpectatorProtocolGateway.teleportAsync(plugin, player, destination);
        return session.recovery().afterWaitingPlacement(player, snapshot, introducing, placement);
    }

    // The generated world's nominal spawn may be in midair. Holding players there
    // during scatter triggers vanilla's floating-player kick on a slow generation.
    private CompletionStage<Boolean> stageOnSurface(
            Player player, PlayerSnapshot snapshot, Location spawn) {
        var world = spawn.getWorld();
        return world.getChunkAtAsync(spawn)
                .thenCompose(
                        chunk ->
                                scheduler.supplyAt(
                                        spawn,
                                        () -> {
                                            int x = spawn.getBlockX(), z = spawn.getBlockZ();
                                            int y =
                                                    world.getHighestBlockYAt(
                                                            x,
                                                            z,
                                                            org.bukkit.HeightMap.MOTION_BLOCKING);
                                            return new Location(
                                                    world,
                                                    x + .5,
                                                    y + 1.01,
                                                    z + .5,
                                                    spawn.getYaw(),
                                                    spawn.getPitch());
                                        }))
                .thenCompose(
                        target ->
                                scheduler.supplyEntity(
                                        player,
                                        () -> {
                                            synchronized (session) {
                                                var admission = admissions.get(snapshot.uuid());
                                                if (admission == null
                                                        || admission.player() != player
                                                        || admission.role() != snapshot
                                                        || admission.placement().isDone()
                                                        || !current(admission)
                                                        || session.state().terminal()
                                                        || session.roundPrepared())
                                                    return CompletableFuture.completedFuture(false);
                                            }
                                            return SpectatorProtocolGateway.teleportAsync(
                                                    plugin, player, target);
                                        }))
                .thenCompose(
                        result ->
                                result == null ? CompletableFuture.completedFuture(false) : result);
    }

    private void record(Admission admission) {
        var snapshot = admission.role();
        CompletionStage<MatchEvent> published;
        synchronized (session) {
            if (!current(admission)) return;
            if (session.state() != MatchState.ROUTING
                    && session.state() != MatchState.COUNTDOWN
                    && session.state() != MatchState.RUNNING) return;
            if (!arrived.add(snapshot.uuid())) return;
            published =
                    session.events()
                            .emit(
                                    MatchEventType.PLAYER_ARRIVED,
                                    Map.of(
                                            "playerId",
                                            snapshot.uuid().toString(),
                                            "role",
                                            snapshot.role().name()));
        }
        scheduler.runGlobal(session::reconcileVisibility);
        trace(snapshot, "player-arrived-publish");
        published.whenComplete(
                (ignored, error) ->
                        trace(
                                snapshot,
                                error == null
                                        ? "player-arrived-published"
                                        : "player-arrived-publish-failed"));
    }

    private void trace(PlayerSnapshot snapshot, String stage) {
        if (session.testRun())
            plugin.getLogger()
                    .info(
                            "TEST_ADMISSION match="
                                    + session.matchId()
                                    + " epoch="
                                    + session.epoch()
                                    + " player="
                                    + snapshot.uuid()
                                    + " role="
                                    + snapshot.role()
                                    + " stage="
                                    + stage
                                    + " atMs="
                                    + System.currentTimeMillis());
    }
}
