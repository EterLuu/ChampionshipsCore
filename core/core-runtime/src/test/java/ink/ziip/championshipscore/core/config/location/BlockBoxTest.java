package ink.ziip.championshipscore.core.config.location;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class BlockBoxTest {
    @Test
    void chunkOriginsIncludeBoundaryBlocksOnBothSidesOfZero() {
        var box = new BlockBox(new Vector(-17, 5, -1), new Vector(-1, 12, 16));
        var locations = new ArrayList<Location>();
        box.addChunkOrigins(null, 8.5, locations);
        assertEquals(
                List.of(
                        new Vector(-32, 8.5, -16),
                        new Vector(-32, 8.5, 0),
                        new Vector(-32, 8.5, 16),
                        new Vector(-16, 8.5, -16),
                        new Vector(-16, 8.5, 0),
                        new Vector(-16, 8.5, 16)),
                locations.stream().map(Location::toVector).toList());
    }

    @Test
    void inclusiveBoundsRetainFractionalOriginsAcrossCopies() {
        var start = new Vector(-2.5, 1, 3);
        var box = new BlockBox(start, new Vector(-1.5, 1, 3));
        start.zero();
        box.min().zero();
        assertEquals(new Vector(2, 1, 1), box.size());
        assertTrue(box.contains(new Vector(-0.51, 1.99, 3.99)));
        assertFalse(box.contains(new Vector(-0.5, 1, 3)));
        assertTrue(box.overlaps(box.translated(new Vector(1, 0, 0))));
        assertFalse(box.overlaps(box.translated(new Vector(2, 0, 0))));
        assertTrue(box.contains(new BlockBox(box.max(), box.max())));
    }
}
