package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.iamnotarobot.CourseFixture;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderPuzzle;

import org.junit.jupiter.api.Test;

class SliderRoomTest {
    private final SliderRoom room = CourseFixture.course().slider();

    @Test
    void onlyTheMarkerAndGripsBelongToEachRail() {
        for (var station : room.stations()) {
            var start = station.rail().toVector();
            int y = start.getBlockY(), z = start.getBlockZ();
            int run = station.rail().yaw() == 90 ? -1 : 1;
            for (int column = -2; column <= SliderPuzzle.LAST + 1; column++) {
                int x = start.getBlockX() + run * column;
                boolean grip = column >= 0 && column <= SliderPuzzle.LAST;
                assertEquals(grip ? column : -1, station.holdingColumn(x, y, z));
                assertEquals(column == -1 || grip ? station.id() : null, room.station(x, y, z));
                assertNull(room.station(x, y + 1, z));
                assertNull(room.station(x, y, z + station.step()));
            }
        }
    }

    @Test
    void proportionalPuzzleFitsOnScreenWithSpaceBetweenRoundTwoNotches() {
        assertEquals(
                SliderPuzzle.coreLeft(0),
                SliderPuzzle.MAP_COLUMNS
                        - SliderPuzzle.coreLeft(SliderPuzzle.LAST)
                        - SliderPuzzle.CORE_SIZE,
                1e-9);
        for (int c = 0; c <= 17; c++)
            assertTrue(
                    SliderPuzzle.coreLeft(c + 5) - SliderPuzzle.coreLeft(c)
                            > SliderPuzzle.CORE_SIZE + SliderPuzzle.OUTLINE);
        for (int row = 1; row <= 7; row++) {
            assertTrue(
                    SliderPuzzle.coreTop(row) - SliderPuzzle.TAB_SIZE - SliderPuzzle.OUTLINE / 2
                            >= 0);
            assertTrue(
                    SliderPuzzle.coreTop(row)
                                    + SliderPuzzle.CORE_SIZE
                                    + SliderPuzzle.TAB_SIZE
                                    + SliderPuzzle.OUTLINE / 2
                            <= SliderPuzzle.MAP_ROWS);
        }
    }
}
