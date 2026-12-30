package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.iamnotarobot.CourseFixture;

import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

class JointPlazaTest {
    private final JointPlaza plaza = CourseFixture.course().joint();

    @Test
    void boundsAndSweepUseHalfOpenIntervals() {
        assertTrue(plaza.contains(new Vector(7.5, 1, 39.5), false));
        assertFalse(plaza.contains(new Vector(6.5, 1, 39.5), false));
        assertFalse(plaza.contains(new Vector(9.5, 14, 58.5), false));
        assertTrue(plaza.contains(new Vector(11.5, 9, 60.5), false));
        assertFalse(plaza.contains(new Vector(9, 1, 82.5), false));
        assertTrue(plaza.contains(new Vector(9, 1, 82.5), true));
        assertTrue(plaza.sweep().overlaps(new BoundingBox(12, 2, 60, 12.6, 3.8, 60.6)));
        assertFalse(plaza.sweep().overlaps(new BoundingBox(33, 1, 60, 33.6, 2.8, 60.6)));
        assertEquals(new Vector(-1.5, 1, 57.5), plaza.ejectTarget(-5));
        assertEquals(new Vector(20.5, 1, 57.5), plaza.ejectTarget(25));
        assertEquals(new Vector(9.5, 1, 57.5), plaza.ejectTarget(Double.NaN));
        assertEquals(new Vector(9.5, 1, 57.5), plaza.ejectTarget(Double.POSITIVE_INFINITY));
        assertEquals(new Vector(10.5, 1, 41.5), plaza.spawns().get(3).toVector());
        assertFalse(plaza.sweep().overlaps(new BoundingBox(7, 0, 59, 8, 1, 60)));
        assertTrue(plaza.sweep().overlaps(new BoundingBox(7, 11, 60, 8, 12, 61)));
        assertTrue(plaza.sweep().overlaps(new BoundingBox(13, 9, 63, 13.6, 10.8, 63.6)));
        assertFalse(plaza.sweep().overlaps(new BoundingBox(28, 9, 63, 28.6, 10.8, 63.6)));
        assertFalse(plaza.sweep().overlaps(new BoundingBox(7, 2, 67, 8, 4, 68)));
        assertTrue(plaza.contains(new Vector(1.5, 2, 60.5), false)); // can enter after excavation
        assertTrue(
                plaza.contains(
                        new Vector(1.5, 1, 60.5), false)); // stand in a fully excavated column
        assertFalse(plaza.digZone().contains(1, 1, 60)); // floor clearance stays uneditable
        assertFalse(plaza.contains(new Vector(19.5, 2, 60.5), false)); // white fixed base
        assertTrue(plaza.chunkInBounds(-3, 2, new Vector()));
        assertTrue(plaza.chunkInBounds(3, 5, new Vector()));
        assertFalse(plaza.chunkInBounds(-4, 2, new Vector()));
        assertFalse(plaza.chunkInBounds(3, 6, new Vector()));
        assertFalse(plaza.chunkInBounds(4, 5, new Vector()));
        assertTrue(plaza.chunkInBounds(4, 5, new Vector(17, 0, 0)));
    }
}
