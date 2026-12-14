package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class GameTimerBarTest {
    @Test
    void sameUuidReconnectReplacesOnlyTheOldConnection() {
        UUID id = UUID.randomUUID();
        Player before = player(id), after = player(id), retained = player(UUID.randomUUID());
        List<Player> viewers = new ArrayList<>(List.of(before, retained));
        List<String> changes = new ArrayList<>();
        BossBar bar =
                proxy(
                        BossBar.class,
                        (p, m, args) -> {
                            switch (m.getName()) {
                                case "getPlayers":
                                    return List.copyOf(viewers);
                                case "removePlayer":
                                    assertSame(before, args[0]);
                                    viewers.removeIf(v -> v == args[0]);
                                    break;
                                case "addPlayer":
                                    assertSame(after, args[0]);
                                    viewers.add((Player) args[0]);
                                    break;
                                default:
                                    throw new AssertionError(m.getName());
                            }
                            changes.add(m.getName());
                            return null;
                        });
        for (int i = 0; i < 2; i++) {
            Set<Player> current = Collections.newSetFromMap(new IdentityHashMap<>());
            current.addAll(List.of(after, retained));
            GameTimerBar.reconcile(bar, current);
        }
        assertEquals(List.of("removePlayer", "addPlayer"), changes);
        assertSame(after, viewers.getLast());
    }

    private static Player player(UUID id) {
        return proxy(
                Player.class,
                (p, m, a) ->
                        switch (m.getName()) {
                            case "getUniqueId" -> id;
                            case "equals" ->
                                    a[0] instanceof Player other && id.equals(other.getUniqueId());
                            case "hashCode" -> id.hashCode();
                            default -> throw new AssertionError(m.getName());
                        });
    }
}
