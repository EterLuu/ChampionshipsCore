package ink.ziip.championshipscore.games.riptiderush.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class RiptideStartersTest {
    @Test
    void actualCountdownCaptureKeepsTheRosterButOnlyScoresPlayersWhoTookPart() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var games = allocate(GameManager.class);
        set(plugin, "gameManager", games);
        set(plugin, "visibilityManager", new PlayerVisibilityManager(plugin));
        var area = InstanceFixture.isolated(RiptideRushSession.class);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        var roster = List.of(a, b, c);
        var shields = new HashSet<UUID>();
        var ledger = new RiptideRoundLedger();
        InstanceFixture.plugin(area, plugin);
        set(area, "visibilityOwner", "test");
        set(area, "roundLedger", ledger);
        InstanceFixture.roster(area, roster);
        set(area, "raftShields", shields);
        Map<UUID, Player> connected = new HashMap<>();
        connected.put(a, player(a, GameMode.ADVENTURE));
        connected.put(c, player(c, GameMode.SPECTATOR));
        var field = field(Bukkit.class, "server");
        var previous = field.get(null);
        field.set(
                null,
                proxy(
                        Server.class,
                        (p, m, args) -> {
                            if (m.getName().equals("getPlayer")) return connected.get(args[0]);
                            throw new AssertionError(m.getName());
                        }));
        try {
            area.captureStarters();
            assertEquals(Set.of(a), shields);
            assertEquals(1, area.getSurvivedPlayerNums());
            assertTrue(area.isEliminated(b));
            assertTrue(area.isEliminated(c));
            connected.put(b, player(b, GameMode.ADVENTURE));
            assertEquals(List.of(connected.get(a)), area.coursePlayers());
            ledger.eliminate(List.of(b, c));
            assertTrue(ledger.flush().isEmpty());
            assertEquals(Map.of(a, 100), ledger.placementBonuses());
            assertEquals(List.of(a), ledger.winners());

            // A new round re-evaluates the original roster, including B. Losing B now counts.
            area.captureStarters();
            assertEquals(Set.of(a, b), shields);
            ledger.eliminate(List.of(b));
            assertEquals(Map.of(a, 4), ledger.flush());
            assertEquals(Map.of(a, 100, b, 70), ledger.placementBonuses());

            connected.clear();
            area.captureStarters();
            assertEquals(0, area.getSurvivedPlayerNums());
            assertTrue(ledger.exhausted());
            ledger.eliminate(roster);
            assertTrue(ledger.flush().isEmpty());
            assertTrue(ledger.placementBonuses().isEmpty());
            assertTrue(ledger.winners().isEmpty());
            assertEquals(roster, area.participants());
        } finally {
            field.set(null, previous);
        }
    }

    private static Player player(UUID id, GameMode mode) {
        return proxy(
                Player.class,
                (p, m, args) ->
                        switch (m.getName()) {
                            case "getUniqueId" -> id;
                            case "isOnline" -> true;
                            case "isDead" -> false;
                            case "getGameMode" -> mode;
                            case "equals" -> p == args[0];
                            default -> throw new AssertionError(m.getName());
                        });
    }
}
