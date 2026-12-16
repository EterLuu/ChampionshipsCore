package ink.ziip.championshipscore.core.config.location;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class VectorConfigTest {
    @Test
    void readsOnlyStructuredFormatsWithFiniteCoordinates() {
        assertNull(VectorConfig.read(null));
        var v = new Vector(-1, 2.5, 3);
        assertThrows(IllegalArgumentException.class, () -> VectorConfig.read(v));
        var map = Map.of("x", -1, "y", 2.5, "z", 3);
        var section = new YamlConfiguration().createSection("position", map);
        for (var raw : List.of(map, section)) assertEquals(v, VectorConfig.read(raw));
        section.set("y", null);
        for (var invalid :
                List.of(
                        section,
                        "-1:2.5:3",
                        "-1,2.5,3",
                        Map.of("==", "Vector", "x", 1, "y", 2, "z", 3),
                        Map.of("x", 1, "z", 2),
                        Map.of("x", "1", "y", 2, "z", 3),
                        new Vector(Double.NaN, 1, 1),
                        "1,2,Infinity",
                        "1:2",
                        "1:2,3",
                        "1,2,3,4",
                        42))
            assertThrows(IllegalArgumentException.class, () -> VectorConfig.read(invalid));
    }

    @Test
    void writesCompactOrderedNumbersAndClearsNulls() {
        var map = VectorConfig.toMap(new Vector(Integer.MIN_VALUE, 0.5, 2147483648D));
        assertEquals(List.of("x", "y", "z"), List.copyOf(map.keySet()));
        assertEquals(List.of(Integer.MIN_VALUE, 0.5, 2147483648L), List.copyOf(map.values()));
        assertThrows(
                IllegalArgumentException.class,
                () -> VectorConfig.toMap(new Vector(0, Double.NaN, 0)));
        var doc = new YamlConfiguration();
        VectorConfig.write(doc, "pos", new Vector());
        VectorConfig.writeList(doc, "positions", List.of(new Vector()));
        assertTrue(doc.contains("pos"));
        assertTrue(doc.contains("positions"));
        VectorConfig.write(doc, "pos", null);
        VectorConfig.writeList(doc, "positions", null);
        assertTrue(doc.getKeys(false).isEmpty());
    }
}
