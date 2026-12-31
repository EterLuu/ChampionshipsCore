package ink.ziip.championshipscore.worker.routing;

import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRespawnLocations;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerRespawnRecovery;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.runtime.bingo.BingoWorkerRuntime;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.world.WorkerTeamScatterService;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;

/** Per-admission reconnection and death recovery, executed on the owning entity thread. */
public final class WorkerPlayerRecovery implements AutoCloseable {

    private final WorkerMatchSession session;
    private final Plugin plugin;
    private final PlatformScheduler scheduler;
    private final MatchManifest manifest;
    private final WorkerConfig config;
    private final WorkerTeamScatterService scatter;
    private final PlayerRespawnRecovery respawns;
    private final Map<UUID, Location> saved = new ConcurrentHashMap<>();
    private final Set<UUID> prepared = ConcurrentHashMap.newKeySet();

    public WorkerPlayerRecovery(
            WorkerMatchSession session,
            Plugin plugin,
            PlatformScheduler scheduler,
            MatchManifest manifest,
            WorkerConfig config,
            WorkerTeamScatterService scatter) {
        this.session = session;
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.manifest = manifest;
        this.config = config;
        this.scatter = scatter;
        this.respawns = new PlayerRespawnRecovery(plugin);
    }

    boolean returning(UUID id) {
        return saved.containsKey(id);
    }

    public void forget(UUID id) {
        saved.remove(id);
        prepared.remove(id);
    }

    public void left(Player player) {
        respawns.cancel(player);
        UUID id = player.getUniqueId();
        // Native revival chooses the current bed, anchor or world spawn. Never
        // undo that placement by restoring coordinates from a previous body.
        if (PlayerStateService.needsRespawn(player)) {
            saved.remove(id);
            return;
        }
        var location = player.getLocation().clone();
        var world = location.getWorld();
        if (world == null || !session.worlds().ownsWorldName(world.getName())) return;
        synchronized (session) {
            var state = session.state();
            if ((state == MatchState.COUNTDOWN || state == MatchState.RUNNING) && session.owns(id))
                saved.put(id, location);
        }
    }

    public Location respawnLocation(PlayerRespawnEvent event) {
        var player = event.getPlayer();
        if (event.getRespawnReason() == PlayerRespawnEvent.RespawnReason.END_PORTAL) {
            var at = event.getRespawnLocation();
            if ((event.isBedSpawn() || event.isAnchorSpawn())
                    && at.getWorld() != null
                    && session.worlds().ownsWorldName(at.getWorld().getName())) return at;
            var overworld = plugin.getServer().getWorld(session.worlds().overworld());
            return overworld == null ? session.spectatorLocation() : overworld.getSpawnLocation();
        }
        return BingoRespawnLocations.eventDestination(
                event,
                session.isPlaying(player.getUniqueId())
                        && !SpectatorStateService.isSpectatorMode(player.getGameMode())
                        && !session.showingResults(),
                world -> session.worlds().ownsWorldName(world.getName()),
                () -> respawnLocation(player.getUniqueId()));
    }

    private Location respawnLocation(UUID id) {
        if (!session.owns(id)) return null;
        if (session.showingResults() || session.isSpectator(id)) return session.spectatorLocation();
        if (!session.isPlaying(id)) return null;
        String name =
                BingoWorkerRuntime.of(session) != null
                                && manifest.scoring().variant().remix() == BingoRemix.NETHER
                        ? session.worlds().nether()
                        : session.worlds().overworld();
        World world = plugin.getServer().getWorld(name);
        return world == null ? null : world.getSpawnLocation();
    }

    public void recover(Player player, boolean death, BooleanSupplier active) {
        var id = player.getUniqueId();
        var expected = session.participant(id);
        if (expected == null) return;
        if (session.showingResults()) {
            scheduler.runEntity(player, () -> waiting(player, expected, active, () -> {}));
            return;
        }
        if (session.state().terminal()) return;
        BooleanSupplier current =
                () ->
                        active.getAsBoolean()
                                && !session.state().terminal()
                                && session.current(expected);
        Supplier<Location> destination =
                () ->
                        expected.role() == ParticipantRole.SPECTATOR
                                ? null
                                : player.getLocation().getY() < player.getWorld().getMinHeight()
                                        ? respawnLocation(id)
                                        : BingoRespawnLocations.recoveryDestination(
                                                player,
                                                world ->
                                                        session.worlds()
                                                                .ownsWorldName(world.getName()),
                                                () -> respawnLocation(id));
        Runnable restore = () -> restore(player, expected);
        if (death) session.travel().forget(id);
        var pending =
                death
                        ? respawns.death(player, expected, current, destination, restore)
                        : respawns.respawn(player, expected, current, destination, restore);
        pending.exceptionally(
                error -> {
                    plugin.getLogger().log(Level.WARNING, "Bingo respawn recovery failed", error);
                    return false;
                });
    }

    public void prepareOnce(Player player, PlayerSnapshot snapshot) {
        if (prepared.contains(snapshot.uuid())) return;
        session.seats().prepareParticipantForRound(player, snapshot, false);
        prepared.add(snapshot.uuid());
    }

    CompletionStage<Boolean> restore(Player player, PlayerSnapshot snapshot) {
        if (!session.connected(player, snapshot)) return CompletableFuture.completedFuture(false);
        if (session.showingResults()) {
            waiting(player, snapshot);
            return CompletableFuture.completedFuture(true);
        }
        if (session.state().terminal()) return CompletableFuture.completedFuture(false);
        var last = saved.remove(snapshot.uuid());
        if (last != null && last.getWorld() != null && last.getY() < last.getWorld().getMinHeight())
            last = respawnLocation(snapshot.uuid());
        session.audience().showSidebar(player, snapshot);
        session.clock().restore(player);
        if (session.introducing())
            return afterWaitingPlacement(player, snapshot, true, restoreQuitLocation(player, last));
        if (snapshot.role() == ParticipantRole.SPECTATOR) {
            session.spectators().applySpectatorState(player);
            if (!SpectatorStateService.isSpectatorMode(player.getGameMode()))
                return CompletableFuture.completedFuture(false);
            return session.travel().teleportSpectator(player, session.spectatorLocation(), null);
        }
        if (session.state() == MatchState.COUNTDOWN && session.runtime().survivalRecovery()) {
            var at = session.runtime().placedSpawn(snapshot.uuid());
            if (at != null)
                return restoreScatter(player, snapshot, at, restoreQuitLocation(player, at));
        }
        if (!session.roundPrepared())
            return afterWaitingPlacement(
                    player, snapshot, false, restoreQuitLocation(player, last));
        if (session.runtime().survivalRecovery()) {
            // Survival state and inventory are still their own. In particular, reconnects
            // must not reset health, consume a second anchor charge or release a frozen hunter.
            if (PlayerStateService.needsRespawn(player))
                return CompletableFuture.completedFuture(false);
            if (last == null && session.worlds().triad().contains(player.getWorld()))
                return CompletableFuture.completedFuture(true);
            if (last == null
                    || last.getWorld() == null
                    || !session.worlds().triad().contains(last.getWorld()))
                last = session.runtime().spawn(snapshot.uuid());
            return restoreQuitLocation(player, last);
        }
        // Saving a waiting-room position is not evidence of having received a kit.
        return afterPlacement(
                player,
                snapshot,
                restoreRoundLocation(player, snapshot, last),
                session::roundPrepared,
                () -> {
                    boolean preserve = prepared.contains(snapshot.uuid());
                    session.seats().prepareParticipantForRound(player, snapshot, preserve);
                    prepared.add(snapshot.uuid());
                });
    }

    CompletionStage<Boolean> restoreScatter(
            Player player, PlayerSnapshot role, Location at, CompletionStage<Boolean> placement) {
        return placement.thenCompose(
                moved -> {
                    if (!Boolean.TRUE.equals(moved))
                        return CompletableFuture.completedFuture(false);
                    return scheduler
                            .supplyEntity(
                                    player,
                                    () -> {
                                        if (!plugin.isEnabled()
                                                || !session.connected(player, role)
                                                || !session.isPlaying(role.uuid())
                                                || at.getWorld() == null
                                                || player.getWorld() != at.getWorld()
                                                || !session.worlds()
                                                        .triad()
                                                        .contains(at.getWorld())) return false;
                                        player.setGameMode(GameMode.SURVIVAL);
                                        return player.getGameMode() == GameMode.SURVIVAL;
                                    })
                            .thenApply(Boolean.TRUE::equals);
                });
    }

    public void waiting(Player player, PlayerSnapshot snapshot) {
        waiting(player, snapshot, () -> {});
    }

    public void waiting(Player player, PlayerSnapshot snapshot, Runnable display) {
        waiting(player, snapshot, () -> true, display);
    }

    private void waiting(
            Player player, PlayerSnapshot snapshot, BooleanSupplier active, Runnable display) {
        // Round recovery is already closed at settlement. Folia removes the player from
        // the source region during respawn, so even an entity task must yield after it.
        class ResultPlacement implements Runnable {
            private boolean requested;

            @Override
            public void run() {
                if (!plugin.isEnabled()
                        || !active.getAsBoolean()
                        || !session.showingResults()
                        || !session.connected(player, snapshot)) return;
                if (!plugin.getServer().isOwnedByCurrentRegion(player)) {
                    scheduler.runEntity(player, this);
                    return;
                }
                boolean dead = PlayerStateService.needsRespawn(player);
                if (dead || !player.isValid()) {
                    if (dead && !requested) {
                        requested = true;
                        player.spigot().respawn();
                    }
                    scheduler.runEntity(player, this);
                    return;
                }
                applyWaitingState(player, snapshot);
                display.run();
            }
        }
        new ResultPlacement().run();
    }

    private void applyWaitingState(Player player, PlayerSnapshot snapshot) {
        player.setFireTicks(0);
        player.setFallDistance(0);
        if (snapshot.role() == ParticipantRole.SPECTATOR)
            session.spectators().applySpectatorState(player);
        else {
            PlayerStateService.resetVitals(player);
            session.audience().showSidebar(player, snapshot);
            session.spectators().clearMode(player);
            player.setGameMode(GameMode.ADVENTURE);
        }
    }

    private CompletionStage<Boolean> restoreRoundLocation(
            Player player, PlayerSnapshot snapshot, Location lastQuitLocation) {
        if (session.runtime().survivalRecovery() || scatter.hasPlacedPlayer(snapshot.uuid()))
            return restoreQuitLocation(player, lastQuitLocation);
        BooleanSupplier current =
                () -> session.connected(player, snapshot) && session.isPlaying(snapshot.uuid());
        return scatter.teleportAsync(player, snapshot.teamId(), current)
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure == null || !current.getAsBoolean()) return;
                            plugin.getLogger()
                                    .log(
                                            Level.WARNING,
                                            "Unable to place returning Bingo player at team spawn",
                                            failure);
                            scheduler.runGlobal(
                                    () -> {
                                        if (current.getAsBoolean())
                                            session.round().abort("team-scatter-teleport-failed");
                                    });
                        })
                .thenApply(
                        ignored ->
                                current.getAsBoolean() && scatter.hasPlacedPlayer(snapshot.uuid()));
    }

    private CompletionStage<Boolean> restoreQuitLocation(Player player, Location location) {
        if (location == null) {
            if (session.worlds().ownsWorldName(player.getWorld().getName()))
                return CompletableFuture.completedFuture(true);
            location =
                    session.introducing()
                            ? session.introductionLocation()
                            : session.spectatorLocation();
        }
        if (location == null
                || location.getWorld() == null
                || !session.worlds().ownsWorldName(location.getWorld().getName()))
            return CompletableFuture.completedFuture(false);
        return SpectatorProtocolGateway.teleportAsync(plugin, player, location);
    }

    CompletionStage<Boolean> afterWaitingPlacement(
            Player player,
            PlayerSnapshot snapshot,
            boolean introduction,
            CompletionStage<Boolean> placement) {
        return afterPlacement(
                player,
                snapshot,
                placement,
                () -> !session.roundPrepared() && session.introducing() == introduction,
                () -> {
                    if (snapshot.role() == ParticipantRole.SPECTATOR)
                        session.spectators().applySpectatorState(player);
                    else waitingMode(player, introduction);
                });
    }

    /** Folia may complete placement on a different region, after the original phase has ended. */
    public CompletionStage<Boolean> afterPlacement(
            Player player,
            PlayerSnapshot snapshot,
            CompletionStage<Boolean> placement,
            BooleanSupplier current,
            Runnable restore) {
        return placement.thenCompose(
                moved -> {
                    if (!Boolean.TRUE.equals(moved))
                        return CompletableFuture.completedFuture(false);
                    return scheduler
                            .supplyEntity(
                                    player,
                                    () -> {
                                        if (!plugin.isEnabled()
                                                || session.state().terminal()
                                                || !session.connected(player, snapshot))
                                            return false;
                                        if (current.getAsBoolean()) restore.run();
                                        return true;
                                    })
                            .thenApply(Boolean.TRUE::equals);
                });
    }

    public void waitingMode(Player player, boolean introduction) {
        if (introduction
                && manifest.runtimeRules().introductionMode() == BingoIntroductionMode.SPECTATOR) {
            session.spectators().applyMode(player, session.participant(player.getUniqueId()));
        } else {
            session.spectators().clearMode(player);
            player.setGameMode(GameMode.ADVENTURE);
            player.setInvulnerable(false);
            player.setFlying(false);
            player.setAllowFlight(false);
        }
    }

    @Override
    public void close() {
        respawns.close();
        saved.clear();
        prepared.clear();
    }
}
