package ink.ziip.championshipscore.worker.presentation;

import static ink.ziip.championshipscore.worker.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.*;

class WorkerTeamProjectionTest {
    private final Map<UUID, Player> online = new HashMap<>();
    private final Server server = proxy(Server.class, (p, m, a) -> online.get(a[0]));
    private final Plugin plugin = proxy(Plugin.class, (p, m, a) -> server);
    private final ArrayDeque<Runnable> pending = new ArrayDeque<>();
    private final List<String> updates = new ArrayList<>();
    private final UUID id = UUID.randomUUID();
    private final PlayerSnapshot player = new PlayerSnapshot(id, "A", ParticipantRole.PLAYER, 1);
    private final WorkerTeamProjection teams = projection();

    private WorkerTeamProjection projection() {
        var team = new TeamSnapshot(1, "Red", "red", "#ff5555", List.of(id));
        return new WorkerTeamProjection(
                plugin,
                Map.of(1, team),
                (viewer, key, t, mode, names) -> {
                    assertSame(team, t);
                    updates.add(viewer.getName() + " " + mode + " " + names);
                });
    }

    private Player join(PlayerSnapshot role, String name) {
        var scheduler = proxy(EntityScheduler.class, (p, m, a) -> pending.add((Runnable) a[1]));
        var current =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> role.uuid();
                                    case "getName" -> name;
                                    case "getScheduler" -> scheduler;
                                    case "isOnline" -> online.get(role.uuid()) == p;
                                    default -> throw new AssertionError(m.getName());
                                });
        online.put(role.uuid(), current);
        teams.connected(current, role);
        return current;
    }

    private void flush() {
        while (!pending.isEmpty()) pending.remove().run();
    }

    @Test
    void admissionsAreCoalescedAndOldQuitsCannotRetireReplacements() {
        var original = join(player, "One");
        var spectator =
                new PlayerSnapshot(UUID.randomUUID(), "View", ParticipantRole.SPECTATOR, null);
        join(spectator, "View");
        flush();
        assertEquals(Set.of("One CREATE [One]", "View CREATE [One]"), Set.copyOf(updates));
        updates.clear();
        var second = join(player, "Two");
        teams.disconnected(original);
        teams.connected(second, player);
        flush();
        assertEquals(3, updates.size());
        assertTrue(updates.contains("View REMOVE []"));
        assertTrue(updates.contains("View CREATE [Two]"));
        assertTrue(updates.contains("Two CREATE [Two]"));
        updates.clear();
        teams.remove(id);
        flush();
        assertEquals(Set.of("View REMOVE []", "Two REMOVE []"), Set.copyOf(updates));
    }

    @Test
    void lateAdmissionAndLateRendersCannotRecreateRetiredTeams() {
        join(player, "One");
        teams.clear(new PlatformScheduler(plugin));
        join(player, "Two");
        flush();
        assertTrue(updates.isEmpty());
    }

    @Test
    void sessionIdsArePortableAndDoNotCollideWhenMapsAreReused() {
        assertNotEquals(teams.teamId(1), projection().teamId(1));
        assertTrue(teams.teamId(Integer.MAX_VALUE).length() <= 16);
        assertThrows(IllegalArgumentException.class, () -> teams.teamId(-1));
    }
}
