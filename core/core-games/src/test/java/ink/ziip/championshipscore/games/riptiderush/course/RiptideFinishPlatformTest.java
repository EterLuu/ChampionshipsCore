package ink.ziip.championshipscore.games.riptiderush.course;

import static ink.ziip.championshipscore.games.riptiderush.support.RiptideTestFixtures.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.math.BlockVector3;

import ink.ziip.championshipscore.core.config.location.BlockBox;

import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

class RiptideFinishPlatformTest {
    @Test
    void backgroundContainsEveryAllowedFinishIncludingBothEndpoints() {
        var building = new BlockBox(new Vector(-18, -9, 5), new Vector(40, 19, 27));
        var background = new BlockBox(new Vector(-18, -9, 505), new Vector(40, 19, 693));
        assertTrue(RiptideFinishPlatform.covers(background, building, 500, 650));
        assertFalse(RiptideFinishPlatform.covers(background, building, 499, 650));
        assertFalse(RiptideFinishPlatform.covers(background, building, 500, 667));
        assertFalse(
                RiptideFinishPlatform.covers(
                        background, building.translated(new Vector(-1, 0, 0)), 500, 650));
    }

    @Test
    void boundsFollowAllFourCourseDirectionsAndIncludeTheWholeBuilding() throws Exception {
        var b = new BlockBox(new Vector(-18, -9, 505), new Vector(40, 19, 693));
        for (int[] axis : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            var c = config(new TestWorld(), axis);
            var g = c.resolveGeometry();
            var min = g.worldBounds(b).min();
            var max = g.worldBounds(b).max();
            for (int f : new int[] {505, 693})
                for (int l : new int[] {-18, 40}) {
                    assertTrue(g.blockX(f, l) >= min.getX() && g.blockX(f, l) <= max.getX());
                    assertTrue(g.blockZ(f, l) >= min.getZ() && g.blockZ(f, l) <= max.getZ());
                }
            assertEquals(g.floorY() - 9, min.getY());
            assertEquals(g.floorY() + 19, max.getY());
        }
    }

    @Test
    void malformedOrExcessiveBoundsAreRejected() {
        var snapshot = mock(Clipboard.class);
        when(snapshot.getOrigin()).thenReturn(BlockVector3.ZERO);
        when(snapshot.getMinimumPoint()).thenReturn(BlockVector3.at(-65, 0, 1));
        when(snapshot.getMaximumPoint()).thenReturn(BlockVector3.at(0, 1, 2));
        assertThrows(IllegalArgumentException.class, () -> RiptideFinishPlatform.bounds(snapshot));
        when(snapshot.getMinimumPoint()).thenReturn(BlockVector3.at(-64, -32, 0));
        when(snapshot.getMaximumPoint()).thenReturn(BlockVector3.at(64, 64, 4224));
        assertThrows(IllegalArgumentException.class, () -> RiptideFinishPlatform.bounds(snapshot));
    }
}
