package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.boss.BarColor;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class GameTimerBarTest {
    @Test
    void cuesOnlyDuringPlayOncePerSecondAndResetOnClear() {
        var area = mock(SlotLifecycle.class);
        var audience = mock(GameAudience.class);
        when(area.audience()).thenReturn(audience);
        var timer =
                new GameTimerBar(area) {
                    @Override
                    public void show(String title, int remaining, int duration, BarColor color) {}
                };
        when(area.getGameStageEnum()).thenReturn(GameStageEnum.COUNTDOWN);
        timer.show("", 5, 90);
        when(area.getGameStageEnum()).thenReturn(GameStageEnum.PROGRESS);
        for (int second = 6; second > 0; second--) {
            timer.show("", second, 90);
            timer.show("", second, 90);
        }
        for (int second = 5; second > 0; second--) verify(audience).timerNote(second);
        verifyNoMoreInteractions(audience);
        timer.show("", 1, 90);
        timer.clear();
        timer.show("", 1, 90);
        verify(audience, times(2)).timerNote(1);
    }

    @Test
    void defaultColorUsesClampedOneThird() {
        assertEquals(BarColor.YELLOW, GameTimerBar.defaultColor(0, 20));
        assertEquals(BarColor.RED, GameTimerBar.defaultColor(10, 20));
        assertEquals(BarColor.YELLOW, GameTimerBar.defaultColor(11, 20));
        assertEquals(BarColor.RED, GameTimerBar.defaultColor(15, 45));
        assertEquals(BarColor.YELLOW, GameTimerBar.defaultColor(16, 45));
        assertEquals(BarColor.RED, GameTimerBar.defaultColor(30, 200));
        assertEquals(BarColor.YELLOW, GameTimerBar.defaultColor(31, 200));
    }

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
