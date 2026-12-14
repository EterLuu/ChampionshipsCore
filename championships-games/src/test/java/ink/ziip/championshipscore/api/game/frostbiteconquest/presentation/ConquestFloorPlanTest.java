package ink.ziip.championshipscore.api.game.frostbiteconquest.presentation;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ConquestFloorPlanTest {
    @Test
    void boundsCursorCoordinateCentersAndClampsAtMapEdges() {
        var bounds = new ConquestFloorPlan.Bounds(-100, 100, -100, 100);
        assertEquals(0, bounds.cursorCoordinate(0.5, bounds.minX(), bounds.maxX()));
        assertEquals(127, bounds.cursorCoordinate(100.5, bounds.minX(), bounds.maxX()));
        assertEquals(-127, bounds.cursorCoordinate(-99.5, bounds.minX(), bounds.maxX()));
        assertEquals(127, bounds.cursorCoordinate(500.0, bounds.minX(), bounds.maxX()));
        assertEquals(-128, bounds.cursorCoordinate(-500.0, bounds.minX(), bounds.maxX()));
    }

    @Test
    void degenerateZeroSpanBoundsReturnsCenterZero() {
        var bounds = new ConquestFloorPlan.Bounds(10, 10, 20, 20);
        assertEquals(0, bounds.cursorCoordinate(10.0, bounds.minX(), bounds.maxX()));
        assertEquals(0, bounds.cursorCoordinate(20.0, bounds.minZ(), bounds.maxZ()));
    }
}
