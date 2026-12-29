package ink.ziip.championshipscore.games.frosthunter.mechanics;

import static ink.ziip.championshipscore.games.frosthunter.mechanics.BorderTimeline.State.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.frosthunter.mechanics.BorderTimeline.Frame;
import ink.ziip.championshipscore.games.frosthunter.mechanics.BorderTimeline.Stage;

import org.junit.jupiter.api.Test;

import java.util.List;

class BorderTimelineTest {
    private static BorderTimeline standard() {
        return new BorderTimeline(
                168,
                List.of(
                        new Stage(102, 4, 120, 20, 20, 0),
                        new Stage(34, 2, 80, 20, 20, 90),
                        new Stage(24, 0, 30, 0, 5, 0)));
    }

    @Test
    void timeThresholdWarningThenLinearShrinkAndNextStageInOrder() {
        var border = standard();
        assertEquals(new Frame(IDLE, 168, 168, 0), border.update(1199, 121, 16));
        assertEquals(new Frame(WARNING, 168, 102, 400), border.update(1200, 120, 16));
        assertEquals(new Frame(WARNING, 168, 102, 1), border.update(1599, 101, 16));
        assertEquals(new Frame(SHRINKING, 168, 102, 400), border.update(1600, 100, 16));
        assertEquals(135, border.update(1800, 90, 2).size());
        assertEquals(102.165, border.update(1999, 81, 2).size(), 1e-9);
        assertEquals(new Frame(WARNING, 102, 34, 400), border.update(2000, 80, 16));
        assertEquals(new Frame(SHRINKING, 102, 34, 400), border.update(2400, 60, 16));
        assertEquals(new Frame(IDLE, 34, 34, 0), border.update(2800, 40, 16));
        assertEquals(new Frame(SHRINKING, 34, 24, 100), border.update(3000, 30, 16));
        assertEquals(new Frame(IDLE, 24, 24, 0), border.update(3100, 25, 16));
    }

    @Test
    void teamCountTriggerStaysLatchedAcrossNotBeforeHold() {
        var border = standard();
        assertEquals(WARNING, border.update(0, 180, 4).state());
        assertEquals(SHRINKING, border.update(400, 160, 3).state());
        assertEquals(new Frame(WARNING, 102, 34, 1000), border.update(800, 140, 2));
        assertEquals(WARNING, border.update(1200, 120, 2).state());
        assertEquals(WARNING, border.update(1799, 91, 3).state());
        assertEquals(new Frame(SHRINKING, 102, 34, 400), border.update(1800, 90, 3));
        assertEquals(68, border.update(2000, 80, 2).size());
    }

    @Test
    void skipsNonShrinkingStagesAndHonorsDisabledTriggers() {
        var border =
                new BorderTimeline(
                        32,
                        List.of(
                                new Stage(40, 1, 0, 100, 1, 0),
                                new Stage(32, 2, 20, 10, 1, 0),
                                new Stage(10, 2, 0, 0, 2, 0)));
        assertEquals(IDLE, border.update(0, 0, 3).state());
        assertEquals(new Frame(SHRINKING, 32, 10, 40), border.update(1, 0, 2));
        assertEquals(10, border.update(41, 0, 2).size());
        assertThrows(IllegalArgumentException.class, () -> border.update(0, 10, 1));
    }

    @Test
    void overtimeInterruptsMidLerpWithoutSnappingOrRetriggering() {
        var border = standard();
        border.update(0, 130, 4);
        border.update(400, 110, 4);
        assertEquals(new Frame(SHRINKING, 135, 125, 100), border.overtime(600, 5, 5));
        assertEquals(new Frame(SHRINKING, 130, 125, 50), border.overtime(650, 5, 5));
        assertEquals(new Frame(IDLE, 125, 125, 0), border.update(700, 0, 2));
        assertEquals(new Frame(IDLE, 125, 125, 0), border.update(1100, 0, 2));
        var small = new BorderTimeline(6, List.of());
        assertEquals(1, small.overtime(0, 5, 5).target());
    }
}
