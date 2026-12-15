package ink.ziip.championshipscore.games.parkourwarrior.config;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckpoint;

import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.List;

class ParkourCourseLoaderTest {
    @Test
    void missingOrdersAndTiesAreStableAndLaterEditsOnlyReachTheNextSnapshot() throws Exception {
        var config = allocate(ParkourWarriorConfig.class);
        var root = new YamlConfiguration();
        config.setCheckpoints(root);
        config.setSpectatorSpawnPoint(new Location(null, 0, 1, 2));
        for (String key : List.of("late", "fallback", "tie")) {
            var row = root.createSection(key);
            row.set("type", "main");
            VectorConfig.write(row, "enter.pos1", new Vector(5, 6, 7));
            VectorConfig.write(row, "enter.pos2", new Vector(6, 7, 8));
            VectorConfig.write(row, "sub-checkpoints.one.pos1", new Vector(7, 8, 9));
            VectorConfig.write(row, "sub-checkpoints.one.pos2", new Vector(8, 9, 10));
        }
        root.set("late.order", 10);
        root.set("tie.order", 2);
        var first = ParkourCourseLoader.load(config);
        assertEquals(List.of("fallback", "tie", "late"), ParkourCourseLoader.orderedKeys(root));
        assertEquals(
                ParkourCourseLoader.orderedKeys(root),
                first.stream().map(PKWCheckpoint::getOriginName).toList());
        root.set("late.enter.pos1", java.util.Map.of("x", 40, "y", 6, "z", 7));
        root.set("late.order", 1);
        var second = ParkourCourseLoader.load(config);
        assertEquals("late", second.getFirst().getOriginName());
        assertEquals(5, first.getLast().getEnter().getPos1().getBlockX());
        assertEquals(40, second.getFirst().getEnter().getPos1().getBlockX());
        root.set("tie.sub-checkpoints.one.pos2", null);
        assertTrue(
                assertThrows(IllegalArgumentException.class, () -> ParkourCourseLoader.load(config))
                        .getMessage()
                        .contains("tie.sub-checkpoints.one"));
        assertEquals(3, second.size());
    }
}
