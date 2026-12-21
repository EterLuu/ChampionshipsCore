package ink.ziip.championshipscore.platform.bukkit.minehunt.tracking;

import static ink.ziip.championshipscore.minehunt.rules.tracking.CompassVectorQuantizer.Source.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class RunnerPositionTrackerTest {
    @Test
    void departureIsScopedByRunnerAndOriginAndLiveTakesPrecedence() {
        var tracker = new RunnerPositionTracker();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var overworld = new RunnerPositionSnapshot("hunt_g1", 100.25, 64, 9.05, "runner");
        var nether = new RunnerPositionSnapshot("hunt_g1_nether", 12, 72, 1, "runner");
        var end = new RunnerPositionSnapshot("hunt_g1_the_end", 100, 49, 0, "runner");
        tracker.publish(first, overworld);
        assertEquals(LIVE, tracker.resolve(first, overworld.world()).source());
        tracker.depart(first, overworld);
        tracker.publish(first, nether);
        tracker.publish(second, nether);
        assertEquals(UNAVAILABLE, tracker.resolve(second, overworld.world()).source());
        assertEquals(UNAVAILABLE, tracker.resolve(first, "hunt_g2").source());
        assertEquals(PORTAL, tracker.resolve(first, overworld.world()).source());
        assertSame(overworld, tracker.resolve(first, overworld.world()).position());
        tracker.depart(first, nether);
        tracker.publish(first, end);
        assertSame(nether, tracker.resolve(first, nether.world()).position());
        assertSame(overworld, tracker.resolve(first, overworld.world()).position());
        tracker.offline(first);
        assertNull(tracker.resolve(first, overworld.world()).position());
        tracker.publish(first, overworld);
        assertEquals(LIVE, tracker.resolve(first, overworld.world()).source());
    }

    @Test
    void cyclingSkipsEliminatedRunnersAndWraps() {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var ids = List.of(a, b);
        assertEquals(a, MineHuntCompassSupport.select(ids, null, false));
        assertEquals(a, MineHuntCompassSupport.select(ids, a, false));
        assertEquals(b, MineHuntCompassSupport.select(ids, a, true));
        assertEquals(a, MineHuntCompassSupport.select(ids, b, true));
        assertEquals(a, MineHuntCompassSupport.select(List.of(a), b, true));
        assertNull(MineHuntCompassSupport.select(List.of(), b, true));
    }
}
