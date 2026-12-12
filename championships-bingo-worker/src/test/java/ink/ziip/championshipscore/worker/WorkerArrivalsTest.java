package ink.ziip.championshipscore.worker;

import static ink.ziip.championshipscore.worker.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.*;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

class WorkerArrivalsTest {
    private final UUID id = UUID.randomUUID();
    private final PlayerSnapshot role = new PlayerSnapshot(id, "Player", ParticipantRole.PLAYER, 1);
    private final Map<UUID, PlayerSnapshot> roster = new HashMap<>(Map.of(id, role));
    private final AtomicReference<Player> connected = new AtomicReference<>();
    private final Server server = proxy(Server.class, (p, m, a) -> connected.get());
    private final Plugin plugin = proxy(Plugin.class, (p, m, a) -> server);
    private final MatchStateMachine state = new MatchStateMachine();
    private final WorkerArrivals arrivals;

    WorkerArrivalsTest() throws Exception {
        var session = allocate(WorkerMatchSession.class);
        set(session, "participants", new WorkerRoster(roster));
        set(session, "lifecycle", state);
        state.transitionTo(MatchState.PREPARING);
        state.transitionTo(MatchState.READY);
        state.transitionTo(MatchState.ROUTING);
        arrivals = new WorkerArrivals(session, plugin, new PlatformScheduler(plugin), null);
    }

    @Test
    void rejectedAndRetiredEntityWorkCompletesWithoutAdmitting() {
        for (boolean retire : List.of(true, false)) {
            var entity =
                    proxy(
                            EntityScheduler.class,
                            (p, m, a) -> {
                                if (retire) ((Runnable) a[2]).run();
                                return retire;
                            });
            var player =
                    proxy(
                            Player.class,
                            (p, m, a) -> m.getName().equals("getUniqueId") ? id : entity);
            connected.set(player);
            var admission = arrivals.admit(player, role).toCompletableFuture();
            assertTrue(admission.isDone());
            assertFalse(admission.join());
            assertFalse(arrivals.ready(List.of(role)));
        }
    }

    @Test
    void reconnectWaitsForSuccessfulPlacementBeforePublishing() {
        var player = proxy(Player.class, (p, m, a) -> id);
        connected.set(player);
        var placement = new CompletableFuture<Boolean>();
        var admitted = arrivals.afterPlacement(player, role, placement).toCompletableFuture();
        assertFalse(admitted.isDone());
        assertFalse(arrivals.ready(List.of(role)));
        placement.complete(false);
        assertFalse(admitted.join());
        assertFalse(arrivals.ready(List.of(role)));
    }

    @Test
    void staleTeleportCannotPublishForANewConnectionRoleOrFinishedMatch() {
        var original = proxy(Player.class, (p, m, a) -> id);
        connected.set(proxy(Player.class, (p, m, a) -> id));
        assertFalse(
                arrivals.afterPlacement(original, role, CompletableFuture.completedFuture(true))
                        .toCompletableFuture()
                        .join());
        connected.set(original);
        roster.put(id, new PlayerSnapshot(id, "Player", ParticipantRole.PLAYER, 1));
        assertFalse(
                arrivals.afterPlacement(original, role, CompletableFuture.completedFuture(true))
                        .toCompletableFuture()
                        .join());
        roster.put(id, role);
        state.transitionTo(MatchState.ABORTED);
        assertFalse(
                arrivals.afterPlacement(original, role, CompletableFuture.completedFuture(true))
                        .toCompletableFuture()
                        .join());
        assertFalse(arrivals.ready(List.of(role)));
    }
}
