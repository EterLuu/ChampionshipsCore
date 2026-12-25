package ink.ziip.championshipscore.worker.spectator;

import static ink.ziip.championshipscore.worker.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.routing.WorkerTravel;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.session.WorkerRoster;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.*;

class WorkerSpectatorTeleportsTest {
    private final PlayerSnapshot source =
            new PlayerSnapshot(UUID.randomUUID(), "Viewer", ParticipantRole.SPECTATOR, null);
    private final PlayerSnapshot target =
            new PlayerSnapshot(UUID.randomUUID(), "Player", ParticipantRole.PLAYER, 1);
    private final List<Runnable> queued = new ArrayList<>();
    private final List<Runnable> retired = new ArrayList<>();
    private final Map<UUID, Player> online = new HashMap<>();
    private final WorkerTravel travel;
    private final Player viewer;
    private final MatchStateMachine lifecycle = new MatchStateMachine();
    private boolean reject;

    WorkerSpectatorTeleportsTest() throws Exception {
        var session = allocate(WorkerMatchSession.class);
        set(lifecycle, "state", MatchState.RUNNING);
        set(session, "lifecycle", lifecycle);
        set(
                session,
                "participants",
                new WorkerRoster(Map.of(source.uuid(), source, target.uuid(), target)));
        var server =
                proxy(
                        Server.class,
                        (p, m, a) -> {
                            assertEquals("getPlayer", m.getName());
                            return online.get(a[0]);
                        });
        var plugin =
                proxy(
                        Plugin.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getServer" -> server;
                                    case "isEnabled" -> true;
                                    default -> throw new AssertionError(m);
                                });
        set(session, "plugin", plugin);
        viewer = player(source);
        online.put(source.uuid(), viewer);
        online.put(target.uuid(), player(target));
        travel = new WorkerTravel(session, plugin, new PlatformScheduler(plugin));
    }

    private Player player(PlayerSnapshot member) {
        var scheduler =
                proxy(
                        EntityScheduler.class,
                        (p, m, a) -> {
                            assertEquals("execute", m.getName());
                            if (reject) return false;
                            queued.add((Runnable) a[1]);
                            retired.add((Runnable) a[2]);
                            return true;
                        });
        return proxy(
                Player.class,
                (p, m, a) ->
                        switch (m.getName()) {
                            case "getUniqueId" -> member.uuid();
                            case "isOnline" -> true;
                            case "isDead" -> false;
                            case "getScheduler" -> scheduler;
                            default -> throw new AssertionError("stale entity access " + m);
                        });
    }

    @Test
    void newSelectionAndTargetDepartureInvalidateOnlyTheirOwnRequest() {
        var first = travel.teleportSpectator(viewer, null, target.uuid());
        var next = travel.teleportSpectator(viewer, null, target.uuid());
        assertFalse(first.join());
        queued.getFirst().run();
        assertFalse(next.isDone());
        travel.forget(target.uuid());
        assertFalse(next.join());
        queued.getLast().run();
    }

    @Test
    void schedulerRejectionAndRetirementCompleteTheRequest() {
        reject = true;
        assertFalse(travel.teleportSpectator(viewer, null, target.uuid()).join());
        reject = false;
        var request = travel.teleportSpectator(viewer, null, target.uuid());
        retired.getFirst().run();
        assertFalse(request.join());
    }

    @Test
    void replacementConnectionCannotSupplyLocationEvenWithSameRosterEntry() {
        var request = travel.teleportSpectator(viewer, null, target.uuid());
        online.put(target.uuid(), player(target));
        queued.getFirst().run();
        assertFalse(request.join());
    }

    @Test
    void closingAndSettlingPreventLateCaptures() {
        var request = travel.teleportSpectator(viewer, null, target.uuid());
        travel.close();
        assertFalse(request.join());
        queued.getFirst().run();
        assertFalse(travel.teleportSpectator(viewer, null, target.uuid()).join());
        assertEquals(1, queued.size());
    }

    @Test
    void settlementCancelsOldWorkWhileAttachedViewersCanMakeANewSelectionAfterwards() {
        var request = travel.teleportSpectator(viewer, null, target.uuid());
        lifecycle.transitionTo(MatchState.SETTLING);
        travel.clear();
        assertFalse(request.join());
        assertFalse(travel.teleportSpectator(viewer, null, target.uuid()).join());
        assertEquals(1, queued.size());
        lifecycle.transitionTo(MatchState.FINISHED);
        var next = travel.teleportSpectator(viewer, null, target.uuid());
        assertEquals(2, queued.size());
        travel.close();
        assertFalse(next.join());
    }

    @Test
    void automaticAdmissionFollowsTheManualSelectionAcrossSupersession() {
        var initial = travel.teleportSpectator(viewer, null, null);
        assertFalse(initial.isDone());
        var first = travel.teleportSpectator(viewer, null, target.uuid());
        var second = travel.teleportSpectator(viewer, null, target.uuid());
        assertFalse(first.join());
        assertFalse(initial.isDone());
        queued.getFirst().run();
        assertFalse(initial.isDone());
        assertTrue(second.complete(true));
        assertTrue(initial.join());
    }
}
