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
    private final WorkerMatchSession session;

    WorkerArrivalsTest() throws Exception {
        session = allocate(WorkerMatchSession.class);
        set(session, "participants", new WorkerRoster(roster));
        set(session, "lifecycle", state);
        set(
                session,
                "manifest",
                ink.ziip.championshipscore.worker.support.WorkerPresentationFixture.manifest(
                        3, BingoRemix.NONE, Map.of()));
        state.transitionTo(MatchState.PREPARING);
        state.transitionTo(MatchState.READY);
        state.transitionTo(MatchState.ROUTING);
        arrivals = new WorkerArrivals(session, plugin, new PlatformScheduler(plugin), null);
        set(session, "arrivals", arrivals);
        var clock = new WorkerMatchClock(session, null, session.manifest(), System::nanoTime);
        clock.close();
        set(session, "clock", clock);
        var preparation = new WorkerPreparation(null, 0, 0, 0);
        preparation.close();
        set(session, "preparation", preparation);
    }

    @SuppressWarnings("unchecked")
    private Set<UUID> arrived() throws Exception {
        return (Set<UUID>) field(WorkerArrivals.class, "arrived").get(arrivals);
    }

    @Test
    void dailyCommitUsesOnlyRemainingLiveSeatsAndNeverChangesScoringTeams() throws Exception {
        var frozen = session.manifest().participants();
        roster.clear();
        frozen.forEach(player -> roster.put(player.uuid(), player));
        var leaving = frozen.get(0);
        var joining = frozen.get(1);
        arrived().add(leaving.uuid());
        assertFalse(session.startCommit().toCompletableFuture().join());
        var party = Set.of(leaving.uuid(), frozen.get(2).uuid());
        assertEquals(Set.of(leaving), session.removeRoles(party, ParticipantRole.PLAYER));
        arrivals.forget(leaving.uuid());
        assertTrue(session.removeRoles(party, ParticipantRole.PLAYER).isEmpty());
        assertFalse(session.startCommit().toCompletableFuture().join());
        arrived().add(joining.uuid());
        assertTrue(session.startCommit().toCompletableFuture().join());
        assertTrue(session.startCommit().toCompletableFuture().join());
        assertEquals(MatchState.COUNTDOWN, state.state());
        assertEquals(3, session.manifest().participants().size());
        assertTrue(session.manifest().teams().getFirst().members().contains(leaving.uuid()));
    }

    @Test
    void retainedDailySeatMustArriveAndEmptyRosterCannotStart() throws Exception {
        var retained = new PlayerSnapshot(id, "Player", ParticipantRole.PLAYER, 1, false);
        roster.put(id, retained);
        set(session, "plugin", plugin);
        connected.set(proxy(Player.class, (p, m, a) -> id));
        assertEquals(id.toString(), arrivals.retainOnlinePlayers());
        assertFalse(arrivals.ready());
        arrived().add(id);
        assertTrue(arrivals.ready());
        session.removeRoles(Set.of(id), ParticipantRole.PLAYER);
        assertFalse(session.startCommit().toCompletableFuture().join());
        assertEquals(MatchState.ROUTING, state.state());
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
            assertFalse(arrivals.ready());
        }
    }

    @Test
    void reconnectWaitsForSuccessfulPlacementBeforePublishing() {
        var player = proxy(Player.class, (p, m, a) -> id);
        connected.set(player);
        var placement = new CompletableFuture<Boolean>();
        var admitted = arrivals.afterPlacement(player, role, placement).toCompletableFuture();
        assertFalse(admitted.isDone());
        assertFalse(arrivals.ready());
        placement.complete(false);
        assertFalse(admitted.join());
        assertFalse(arrivals.ready());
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
        assertFalse(arrivals.ready());
    }
}
