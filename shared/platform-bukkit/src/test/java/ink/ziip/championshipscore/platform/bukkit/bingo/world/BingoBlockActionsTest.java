package ink.ziip.championshipscore.platform.bukkit.bingo.world;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

class BingoBlockActionsTest {
    private final AtomicLong time = new AtomicLong();
    private final BingoBlockActions actions = new BingoBlockActions(time::get);
    private final UUID one = UUID.randomUUID(), two = UUID.randomUUID();
    private final World world = world();
    private final Location origin = new Location(world, 0, 64, 0);

    @Test
    void acceleratedTicksDriveBothActionWindowsWithoutSleeping() {
        var clock =
                new ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock(time::get);
        var game = new BingoBlockActions(clock::nanos);
        game.placePumpkin(one, origin);
        game.brush(one, origin);
        time.set(100);
        assertEquals(5000, clock.millis());
        assertEquals(one, game.recentPlacer(origin));
        time.incrementAndGet();
        assertNull(game.recentPlacer(origin));
        time.set(300);
        assertTrue(game.completeBrush(one, origin));
        game.brush(one, origin);
        time.addAndGet(301);
        assertFalse(game.completeBrush(one, origin));
    }

    @Test
    void aBrushDropMustBelongToTheSamePlayerWorldAndBlockAndCanOnlyCountOnce() {
        actions.brush(one, origin);
        assertFalse(actions.completeBrush(two, origin));
        World other = world();
        assertFalse(actions.completeBrush(one, new Location(other, 0, 64, 0)));
        assertFalse(actions.completeBrush(one, origin.clone().add(1, 0, 0)));
        time.set(TimeUnit.SECONDS.toNanos(15));
        assertTrue(actions.completeBrush(one, origin));
        assertFalse(actions.completeBrush(one, origin));
        actions.brush(one, origin);
        time.addAndGet(TimeUnit.SECONDS.toNanos(15) + 1);
        assertFalse(actions.completeBrush(one, origin));
    }

    @Test
    void simultaneousPumpkinPlacementsDoNotOverwriteAnotherRegion() {
        actions.placePumpkin(one, origin);
        time.incrementAndGet();
        var distant = origin.clone().add(800, 0, 0);
        actions.placePumpkin(two, distant);
        assertEquals(one, actions.recentPlacer(origin.clone().add(8, 0, 0)));
        assertEquals(two, actions.recentPlacer(distant));
        assertNull(actions.recentPlacer(origin.clone().add(9, 0, 0)));
        time.addAndGet(TimeUnit.SECONDS.toNanos(5));
        assertNull(actions.recentPlacer(origin));
        assertEquals(two, actions.recentPlacer(distant));
        time.incrementAndGet();
        assertNull(actions.recentPlacer(distant));
    }

    @Test
    void disconnectAndLayoutReplacementCannotInheritBlockHistory() {
        actions.brush(one, origin);
        actions.placePumpkin(one, origin);
        var next = new BingoBlockActions(time::get);
        assertFalse(next.completeBrush(one, origin));
        assertNull(next.recentPlacer(origin));
        actions.forget(one);
        assertFalse(actions.completeBrush(one, origin));
        assertNull(actions.recentPlacer(origin));
    }

    private static World world() {
        var id = UUID.randomUUID();
        return (World)
                Proxy.newProxyInstance(
                        World.class.getClassLoader(),
                        new Class[] {World.class},
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUID" -> id;
                                    case "equals" -> p == a[0];
                                    case "hashCode" -> id.hashCode();
                                    default -> throw new AssertionError(m.getName());
                                });
    }
}
