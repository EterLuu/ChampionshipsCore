package ink.ziip.championshipscore.games.frostbiteconquest.mechanics;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

class ConquestOffsetTest {
    @Test
    void offsetAppliesToBothWorksAndToHalfField() {
        var works = new ConquestWorks(new Location(null, 0, 0, 0), true, new Vector(1024, 0, -512));
        for (var spans :
                java.util.List.of(
                        ConquestWorks.HARBOR_CANAL_BRIDGES, ConquestWorks.HARBOR_DECK_GANGWAYS)) {
            var shifted = works.translated(spans);
            for (int i = 0; i < spans.size(); i++) {
                var local = spans.get(i);
                var moved = shifted.get(i);
                assertEquals(local.minX() + 1024, moved.minX());
                assertEquals(local.maxZ() - 512, moved.maxZ());
                assertTrue(works.engineeringColumn(moved.minX(), moved.maxZ()));
                assertFalse(works.engineeringColumn(local.minX(), local.maxZ()));
            }
        }
        assertFalse(works.sameHalf(1023, 1024));
        assertTrue(works.sameHalf(-1, 1));
    }
}
