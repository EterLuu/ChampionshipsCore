package ink.ziip.championshipscore.worker.runtime;

import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.shared.presentation.SpectatorControlsPresentation;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.runtime.bingo.BingoWorkerRuntime;
import ink.ziip.championshipscore.worker.runtime.minehunt.MineHuntWorkerRuntime;
import ink.ziip.championshipscore.worker.session.WorkerMatchClock;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.world.WorkerTeamScatterService;

import net.kyori.adventure.text.Component;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A fresh game driver for each admission. The host owns transport and world leases. */
public interface WorkerGameRuntime {
    static WorkerGameRuntime create(MatchManifest manifest) {
        WorkerGameRuntime runtime =
                switch (manifest.gameType()) {
                    case BINGO -> new BingoWorkerRuntime(manifest);
                    case MINEHUNT -> new MineHuntWorkerRuntime(manifest);
                };
        runtime.presentation().requireSidelineLabels();
        return runtime;
    }

    WorldMatchPresentation presentation();

    SpectatorControlsPresentation controls();

    boolean prepare(WorkerMatchSession host);

    void start(WorkerMatchSession host);

    void running(WorkerMatchSession host);

    record Settlement(Map<String, String> attributes, Runnable display) {
        public Settlement {
            attributes = Map.copyOf(attributes);
        }
    }

    default void bind(
            WorkerMatchSession session,
            WorkerConfig config,
            MovementAuthority movement,
            PlatformScheduler scheduler,
            WorkerTeamScatterService scatter) {}

    default void recipes(Set<NamespacedKey> keys) {}

    default void joined(Player player) {}

    default void ready(Player player, PlayerSnapshot role) {}

    default void firstArrival(Player player) {}

    default void quit(Player player) {}

    default void forget(UUID id) {}

    default boolean requiredArrival(PlayerSnapshot role, boolean retained) {
        return true;
    }

    default boolean introducing() {
        return false;
    }

    default Location placedSpawn(UUID id) {
        return null;
    }

    default boolean placementReady() {
        return false;
    }

    default boolean spectatorIntroduction() {
        return false;
    }

    default boolean survivalRecovery() {
        return false;
    }

    default boolean protectedPlayer(UUID id) {
        return false;
    }

    default void constrain(PlayerMoveEvent event) {
        event.setCancelled(true);
    }

    default boolean clearDrops() {
        return false;
    }

    default void death(UUID id) {}

    default Location spawn(UUID id) {
        return null;
    }

    default void kit(Player player, PlayerSnapshot role, TeamSnapshot team) {}

    interface Countdown {
        void schedule(
                PlatformScheduler scheduler,
                java.util.function.Consumer<
                                io.papermc.paper.threadedregions.scheduler.ScheduledTask>
                        schedule);

        void tick(long tick);
    }

    default Countdown countdown(
            WorkerMatchSession session, WorkerMatchClock clock, MatchManifest manifest) {
        throw new IllegalStateException("Runtime requires an elapsed clock");
    }

    default void tick(WorkerMatchSession host, Component time) {}

    default void forfeit(UUID id) {}

    default boolean closedRoster() {
        return false;
    }

    default boolean supportsHandoff() {
        return false;
    }

    default Settlement decide(String reason) {
        return null;
    }

    void show(Player player, PlayerSnapshot role);

    void hide(Player player);

    default void updateSidebar() {}

    default void detach() {}

    default void close() {}

    default void portalDeparture(
            org.bukkit.entity.Entity entity,
            org.bukkit.Location from,
            org.bukkit.World destination) {}
}
