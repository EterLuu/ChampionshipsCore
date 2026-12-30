package ink.ziip.championshipscore.platform.bukkit.minehunt.tracking;

import static ink.ziip.championshipscore.minehunt.rules.tracking.CompassVectorQuantizer.Source.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings;

import org.bukkit.plugin.Plugin;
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
    void departureGuidesHuntersDuringTransitUntilRunnerGoesOffline() {
        var tracker = new RunnerPositionTracker();
        var runner = UUID.randomUUID();
        var origin = new RunnerPositionSnapshot("hunt_g1", 24, 64, 8, "runner");
        tracker.publish(runner, origin);
        tracker.depart(runner, origin);
        var target = tracker.resolve(runner, origin.world());
        assertEquals(PORTAL, target.source());
        assertSame(origin, target.position());
        assertEquals(UNAVAILABLE, tracker.resolve(runner, "hunt_g1_nether").source());

        tracker.offline(runner);
        var offline = tracker.resolve(runner, origin.world());
        assertEquals(UNAVAILABLE, offline.source());
        assertNull(offline.position());
    }

    @Test
    void automaticUpdatesRememberAvailableRunnerWhileManualCyclingCanSelectOfflineRunner() {
        var tracker = new RunnerPositionTracker();
        var first = new UUID(0, 1);
        var second = new UUID(0, 2);
        var hunter = new UUID(0, 3);
        var runners = Set.of(first, second);
        var plugin = mock(Plugin.class);
        when(plugin.namespace()).thenReturn("minehunt");
        var rules =
                new MineHuntManifestPayload(
                        MineHuntSettings.defaults(), runners, Set.of(hunter), Map.of());
        var compass = new MineHuntCompassSupport(plugin, tracker, rules);
        var online = new RunnerPositionSnapshot("hunt", 10, 64, 0, "second");
        tracker.publish(second, online);
        assertSame(online, compass.resolve(hunter, runners, "hunt", false).position());
        assertEquals(UNAVAILABLE, compass.resolve(hunter, runners, "hunt", true).source());
        assertSame(online, compass.resolve(hunter, runners, "hunt", false).position());
        tracker.publish(first, new RunnerPositionSnapshot("hunt", 5, 64, 0, "first"));
        assertSame(online, compass.resolve(hunter, runners, "hunt", false).position());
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
