package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.bingo.BingoRespawnLocations;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerRespawnRecovery;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;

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
final class WorkerPlayerRecovery implements AutoCloseable {

    private final WorkerMatchSession session;
    private final Plugin plugin;
    private final PlatformScheduler scheduler;
    private final MatchManifest manifest;
    private final WorkerConfig config;
    private final WorkerTeamScatterService scatter;
    private final PlayerRespawnRecovery respawns;
    private final Map<UUID, Location> saved = new ConcurrentHashMap<>();
    private final Set<UUID> prepared = ConcurrentHashMap.newKeySet();

    WorkerPlayerRecovery(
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

    void forget(UUID id) {
        saved.remove(id);
        prepared.remove(id);
    }

    void left(Player player) {
        respawns.cancel(player);
        UUID id = player.getUniqueId();
        var location = player.getLocation().clone();
        var world = location.getWorld();
        if (world == null || !session.worlds().isBingoWorldName(world.getName())) return;
        synchronized (session) {
            var state = session.state();
            if ((state == MatchState.COUNTDOWN || state == MatchState.RUNNING) && session.owns(id))
                saved.put(id, location);
        }
    }

    Location respawnLocation(PlayerRespawnEvent event) {
        var player = event.getPlayer();
        return BingoRespawnLocations.eventDestination(
                event,
                session.isPlaying(player.getUniqueId())
                        && player.getGameMode() != GameMode.SPECTATOR
                        && !session.showingResults(),
                world -> session.worlds().isBingoWorldName(world.getName()),
                () -> respawnLocation(player.getUniqueId()));
    }

    private Location respawnLocation(UUID id) {
        if (!session.owns(id)) return null;
        if (session.showingResults() || session.isSpectator(id)) return session.spectatorLocation();
        if (!session.isPlaying(id)) return null;
        String name =
                manifest.scoring().variant().remix() == BingoRemix.NETHER
                        ? config.nether()
                        : config.overworld();
        World world = plugin.getServer().getWorld(name);
        return world == null ? null : world.getSpawnLocation();
    }

    void recover(Player player, boolean death, BooleanSupplier active) {
        var id = player.getUniqueId();
        var expected = session.participant(id);
        if (expected == null) return;
        if (session.showingResults()) {
            scheduler.runEntityLater(
                    player,
                    () -> {
                        if (!active.getAsBoolean()
                                || !session.showingResults()
                                || !session.connected(player, expected)) return;
                        if (player.isDead()) player.spigot().respawn();
                        waiting(player, expected);
                    },
                    1L);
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
                                                                .isBingoWorldName(world.getName()),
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

    void prepareOnce(Player player, PlayerSnapshot snapshot) {
        if (prepared.contains(snapshot.uuid())) return;
        session.prepareParticipantForRound(player, snapshot, false);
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
        session.showSidebar(player, snapshot);
        session.clock().restore(player);
        if (session.introducing()) {
            if (snapshot.role() == ParticipantRole.SPECTATOR)
                session.spectators().applySpectatorState(player);
            else waitingMode(player, true);
            return restoreQuitLocation(player, last);
        }
        if (snapshot.role() == ParticipantRole.SPECTATOR) {
            session.spectators().applySpectatorState(player);
            return session.travel().teleportSpectator(player, session.spectatorLocation(), null);
        }
        if (!session.roundPrepared()) {
            waitingMode(player, false);
            return restoreQuitLocation(player, last);
        }
        // Saving a waiting-room position is not evidence of having received a kit.
        boolean preserve = prepared.contains(snapshot.uuid());
        session.prepareParticipantForRound(player, snapshot, preserve);
        prepared.add(snapshot.uuid());
        return restoreRoundLocation(player, snapshot, last);
    }

    void waiting(Player player, PlayerSnapshot snapshot) {
        if (!session.showingResults() || !session.connected(player, snapshot)) return;
        player.setFireTicks(0);
        player.setFallDistance(0);
        if (snapshot.role() == ParticipantRole.SPECTATOR)
            session.spectators().applySpectatorState(player);
        else {
            PlayerStateService.resetVitals(player);
            session.showSidebar(player, snapshot);
            session.spectators().clearMode(player);
            player.setGameMode(GameMode.ADVENTURE);
        }
    }

    private CompletionStage<Boolean> restoreRoundLocation(
            Player player, PlayerSnapshot snapshot, Location lastQuitLocation) {
        if (scatter.hasPlacedPlayer(snapshot.uuid()))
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
                                            session.abort("team-scatter-teleport-failed");
                                    });
                        })
                .thenApply(
                        ignored ->
                                current.getAsBoolean() && scatter.hasPlacedPlayer(snapshot.uuid()));
    }

    private CompletionStage<Boolean> restoreQuitLocation(Player player, Location location) {
        if (location == null) return CompletableFuture.completedFuture(true);
        if (location.getWorld() == null) return CompletableFuture.completedFuture(false);
        return player.teleportAsync(location);
    }

    void waitingMode(Player player, boolean introduction) {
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
