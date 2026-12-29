package ink.ziip.championshipscore.games.frosthunter.runtime;

import static ink.ziip.championshipscore.games.frosthunter.runtime.HuntTimeline.Phase.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.GamesConfig;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

class HuntTimelineTest {
    private final HuntTimeline clock =
            new HuntTimeline(GamesConfig.defaults().frostHunter().rules(), 180);

    private void advance(int ticks, int teams) {
        for (int i = 1; i <= ticks; i++) {
            clock.advance();
            assertEquals(i == ticks, clock.transition(teams), "tick " + clock.tick());
        }
    }

    @Test
    void exclusivePhaseDeadlinesAndOvertime() {
        assertEquals(PEACE, clock.phase());
        assertEquals(30, clock.remaining());
        advance(600, 16);
        assertEquals(HUNT, clock.phase());
        assertEquals(180, clock.remaining());
        advance(3600, 2);
        assertEquals(OVERTIME, clock.phase());
        advance(400, 2);
        assertEquals(END, clock.phase());
    }

    @Test
    void recheckRetainsFirstDeadlineWhenLastTeamAlsoDies() {
        advance(600, 2);
        clock.checkCompletion(1);
        for (int i = 0; i < 10; i++) {
            clock.advance();
            assertFalse(clock.transition(1));
        }
        advance(10, 0);
        assertEquals(END, clock.phase());
    }

    @Test
    void recheckIsCancelledIfTwoTeamsRemain() {
        advance(600, 2);
        clock.checkCompletion(1);
        for (int i = 0; i < 20; i++) {
            clock.advance();
            assertFalse(clock.transition(2));
        }
        clock.synchronize(0);
        assertTrue(clock.transition(2));
        assertEquals(OVERTIME, clock.phase());
    }

    @Test
    void evenlySpacedSpawnsAreShuffledIndependently() {
        var teams = IntStream.range(0, 12).boxed().toList();
        var slots = HuntTimeline.seating(teams, 16, new Random(6));
        assertEquals(List.of(0, 1, 2, 4, 5, 6, 8, 9, 10, 12, 13, 14), List.copyOf(slots.values()));
        assertNotEquals(slots, HuntTimeline.seating(teams, 16, new Random(7)));
        assertEquals(
                List.of(0, 8),
                List.copyOf(HuntTimeline.seating(List.of(1, 2), 16, new Random(8)).values()));
    }
}
