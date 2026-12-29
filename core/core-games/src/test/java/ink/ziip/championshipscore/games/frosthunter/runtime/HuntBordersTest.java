package ink.ziip.championshipscore.games.frosthunter.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.frosthunter.mechanics.BorderTimeline.*;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

class HuntBordersTest {
    static Player viewer() {
        var p = mock(Player.class);
        var current = new AtomicReference<WorldBorder>();
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.getWorldBorder()).thenAnswer(c -> current.get());
        doAnswer(
                        c -> {
                            current.set(c.getArgument(0));
                            return null;
                        })
                .when(p)
                .setWorldBorder(any());
        return p;
    }

    @Test
    void independentViewersResyncFromCurrentLerpWithoutRedundantPackets() {
        var first = viewer();
        var other = viewer();
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayer(first.getUniqueId())).thenReturn(first);
            bukkit.when(() -> Bukkit.getPlayer(other.getUniqueId())).thenReturn(other);
            bukkit.when(Bukkit::createWorldBorder).thenAnswer(c -> mock(WorldBorder.class));
            var borders = new HuntBorders(new Location(null, 2, 64, -6), 168);
            borders.apply(first, false);
            borders.apply(other, false);
            var a = first.getWorldBorder();
            assertNotSame(a, other.getWorldBorder());
            verify(a).setWarningTimeTicks(0);
            verify(a).setDamageAmount(0);
            verify(a).setCenter(2, -6);
            borders.update(50, new Frame(State.SHRINKING, 168, 68, 100));
            borders.update(70, new Frame(State.SHRINKING, 148, 68, 80));
            verify(first, times(2)).setWorldBorder(a);
            verify(a).changeSize(68, 100);
            borders.warning(first, 23);
            borders.warning(first, 23);
            verify(a).setWarningDistance(23);
            borders.apply(first, true);
            var order = inOrder(a, first);
            order.verify(a).setSize(148);
            order.verify(a).changeSize(68, 80);
            order.verify(first).setWorldBorder(a);
            borders.clear(first);
            assertNull(first.getWorldBorder());
            assertNotNull(other.getWorldBorder());
            borders.close();
            borders.close();
            assertNull(other.getWorldBorder());
            verify(first).setWorldBorder(null);
        }
    }
}
