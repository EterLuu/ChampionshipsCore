package ink.ziip.championshipscore.games.laserbox.config;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.laserbox.LaserBoxManager;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.World;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.stream.IntStream;

class LaserBoxConfigTest {
    private static Map<String, Integer> point(int x) {
        return Map.of("x", x, "y", 1, "z", 5, "yaw", 45, "pitch", -3);
    }

    private static Map<String, Object> lane(int x) {
        return Map.of(
                "bounds",
                Map.of(
                        "min", Map.of("x", x, "y", 0, "z", 0),
                        "max", Map.of("x", x + 5, "y", 2, "z", 5)),
                "spawns",
                List.of(point(x)));
    }

    @Test
    void lessonCoordinatesAreSharedAndMaxBlockIsIncluded() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var config = new LaserBoxConfig(plugin, "range");
        var yaml = BundledYaml.load(config.getResourceName());
        yaml.set("prepare.published", true);
        yaml.set("prepare.dirty", false);
        yaml.set("bounds.min", Map.of("x", 0, "y", 0, "z", 0));
        yaml.set("bounds.max", Map.of("x", 10, "y", 5, "z", 5));
        yaml.set("right-spawn-point", point(1));
        yaml.set("left-spawn-point", point(2));
        yaml.set("spawns.spectator", point(3));
        yaml.set("supply-points", List.of(point(4)));
        yaml.set("lesson.spectator", point(3));
        yaml.set("lesson.lanes", IntStream.range(0, 4).mapToObj(i -> lane(i * 10)).toList());
        config.restoreRuntimeConfiguration(yaml.saveToString());
        assertTrue(config.isPrepareReady());
        var copy = (LaserBoxConfig) config.runtimeView("world", 512, 256);
        var lesson = copy.getLesson();
        assertEquals(3, lesson.spectator().x());
        var last = lesson.lanes().getLast();
        assertEquals(30, last.spawns().getFirst().x());
        assertTrue(last.bounds().contains(new Vector(35.9, 2.5, 5.9)));
        assertFalse(last.bounds().contains(new Vector(36, 2, 5)));
        var world = mock(World.class);
        when(world.getName()).thenReturn("world");
        var manager = new LaserBoxManager(plugin);
        var session = manager.demandIntroduction(world, config);
        assertNotNull(session);
        assertSame(session, manager.demandIntroduction(world, copy));
        yaml.set("lesson", null);
        config.restoreRuntimeConfiguration(yaml.saveToString());
        assertTrue(config.isPrepareReady());
        assertNull(config.getLesson());
        assertNull(manager.demandIntroduction(world, config));
    }

    @Test
    void missingSpectatorAndInvalidLanesAreReportedTogether() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var logger = mock(Logger.class);
        set(plugin, "logger", logger);
        var config = new LaserBoxConfig(plugin, "broken");
        var yaml = BundledYaml.load(config.getResourceName());
        yaml.set("prepare.published", true);
        yaml.set("prepare.dirty", false);
        yaml.set("bounds.min", Map.of("x", 0, "y", 0, "z", 0));
        yaml.set("bounds.max", Map.of("x", 10, "y", 5, "z", 5));
        yaml.set("supply-points", List.of(point(2), point(11)));
        yaml.set("lesson.lanes", List.of(lane(0), lane(1), Map.of("spawns", List.of(Map.of()))));
        config.restoreRuntimeConfiguration(yaml.saveToString());
        assertFalse(config.isPrepareReady());
        assertNull(config.getLesson());
        String error = config.settingsError();
        verify(logger).severe(error);
        for (String key :
                List.of(
                        "broken",
                        "right-spawn-point",
                        "supply-points[1]",
                        "lesson.spectator",
                        "lesson.lanes",
                        "lesson.lanes[1].bounds",
                        "lesson.lanes[2].bounds",
                        "lesson.lanes[2].spawns[0]")) assertTrue(error.contains(key));
    }
}
