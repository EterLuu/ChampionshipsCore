package ink.ziip.championshipscore.games.acerace.model;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class AceRaceProgressTest {
    @Test
    void gateCreditRequiresAnActiveLap() {
        var race = new AceRaceProgress();
        var player = UUID.randomUUID();
        race.reachPoint(player, 1);
        assertEquals(0, race.nextPoint(player));
        race.startLap(player, 0);
        race.reachPoint(player, 1);
        assertEquals(1, race.nextPoint(player));
        race.completeLap(player, 1);
        race.reachPoint(player, 2);
        assertEquals(0, race.nextPoint(player));
    }

    @Test
    void acceleratedLapAndHudShareTheRoundTick() {
        var tick = new java.util.concurrent.atomic.AtomicLong(500);
        var clock =
                new ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock(tick::get);
        var player = UUID.randomUUID();
        var progress = new AceRaceProgress();
        progress.startLap(player, clock.nanos());
        tick.addAndGet(199);
        assertEquals(9, progress.currentLapSeconds(player, clock.nanos()));
        tick.incrementAndGet();
        assertEquals(10, progress.currentLapSeconds(player, clock.nanos()));
        assertEquals(10000, progress.completeLap(player, clock.nanos()).lapMillis());
    }

    @Test
    void tiedProgressFinishOrderAndLapCrossingsPreservePlacementRanges() {
        var progress = new AceRaceProgress();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        List<UUID> roster = List.of(a, b, c);
        assertEquals(new AceRaceProgress.PlacementRange(1, 3), progress.placement(a, roster, 4));
        progress.startLap(b, 0);
        progress.reachPoint(b, 4);
        progress.startLap(a, 0);
        progress.completeLap(a, 1);
        assertEquals(new AceRaceProgress.PlacementRange(1, 2), progress.placement(a, roster, 4));
        assertEquals(new AceRaceProgress.PlacementRange(1, 2), progress.placement(b, roster, 4));
        assertEquals(1, progress.finish(c));
        assertEquals(0, progress.finish(c));
        assertEquals(new AceRaceProgress.PlacementRange(1, 1), progress.placement(c, roster, 4));
        assertEquals(new AceRaceProgress.PlacementRange(2, 3), progress.placement(a, roster, 4));
        assertEquals(List.of(c), progress.finishedPlayers());
    }

    @Test
    void cacheTracksAllInputsAndReturnedSnapshotsCannotMutateTheRace() {
        var progress = new AceRaceProgress();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        var roster = new ArrayList<>(List.of(a, b));
        var first = progress.placements(roster, 4);
        assertSame(first, progress.placements(List.copyOf(roster), 4));
        assertThrows(UnsupportedOperationException.class, () -> first.clear());
        progress.startLap(a, 0);
        progress.reachPoint(a, 1);
        var advanced = progress.placements(roster, 4);
        assertNotSame(first, advanced);
        assertSame(advanced, progress.placements(roster, 4));
        progress.startLap(b, 0);
        progress.completeLap(b, 1);
        assertEquals(1, progress.placement(b, roster, 4).first());
        assertEquals(2, progress.placement(b, roster, 0).first());
        progress.finish(a);
        roster.remove(a);
        assertEquals(new AceRaceProgress.PlacementRange(0, 0), progress.placement(a, roster, 4));
        assertEquals(2, progress.placement(b, roster, 4).first());
        progress.reset();
        assertEquals(1, progress.placement(b, roster, 4).first());
        assertTrue(progress.finishedPlayers().isEmpty());
        assertEquals(0, progress.completedLaps(b));
        assertEquals(0, progress.nextPoint(a));
    }

    @Test
    void turnsOnlyCountTowardsTotalAndFinishingFreezesTheClock() {
        var race = new AceRaceProgress();
        UUID player = UUID.randomUUID();
        long s = 1_000_000_000L;
        race.startLap(player, s);
        race.startLap(player, 2 * s);
        assertEquals(2, race.currentLapSeconds(player, 3 * s));
        assertEquals(
                new AceRaceProgress.Lap(1, 2500, 2500), race.completeLap(player, 3 * s + s / 2));
        assertFalse(race.lapRunning(player));
        assertEquals(0, race.currentLapSeconds(player, 4 * s));
        assertThrows(IllegalStateException.class, () -> race.completeLap(player, 4 * s));
        race.startLap(player, 5 * s);
        race.completeLap(player, 8 * s);
        race.startLap(player, 9 * s);
        assertEquals(new AceRaceProgress.Lap(3, 4000, 12000), race.completeLap(player, 13 * s));
        race.finish(player);
        race.startLap(player, 14 * s);
        assertFalse(race.lapRunning(player));
        assertEquals(4, race.currentLapSeconds(player, 100 * s));
        assertEquals(2500, race.lapMillis(player, 1).orElseThrow());
        assertEquals(3000, race.lapMillis(player, 2).orElseThrow());
        assertTrue(race.lapMillis(player, 4).isEmpty());
    }

    @Test
    void resetClearsEachClockAndTimesCannotBeNegative() {
        var race = new AceRaceProgress();
        UUID first = UUID.randomUUID(), other = UUID.randomUUID();
        race.startLap(first, 10);
        race.startLap(other, 12);
        assertEquals(new AceRaceProgress.Lap(1, 0, 0), race.completeLap(first, -9_000_000L));
        assertTrue(race.lapRunning(other));
        assertTrue(race.lapMillis(other, 1).isEmpty());
        race.reset();
        assertTrue(race.lapMillis(first, 1).isEmpty());
        assertFalse(race.lapRunning(other));
        assertEquals(0, race.completedLaps(first));
    }
}
