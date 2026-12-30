package ink.ziip.championshipscore.games.riptiderush.config;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.riptiderush.course.RiptideHitwCatalog;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideLevelTemplate;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideLevelType;
import ink.ziip.championshipscore.games.riptiderush.support.RiptideTestFixtures;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

class RiptideRushConfigTest {
    @Test
    void callerEditsCannotChangeLoadedTemplates() throws Exception {
        var config = RiptideTestFixtures.config();
        var template = RiptideHitwCatalog.templates().getFirst();
        var row = new HashMap<>(template.serialize());
        var building = new HashMap<>(template.blueprint().serialize());
        row.put("building", building);
        var input = new ArrayList<>(List.of(row));
        var source = RiptideTestFixtures.defaults();
        source.set("course.pool", input);
        config.loadFromConfiguration(source);
        var resolved = config.getTemplates();
        row.put("enabled", false);
        building.put("schematic", "invalid");
        input.clear();
        assertEquals(List.of(template), config.getTemplates());
        assertThrows(UnsupportedOperationException.class, () -> resolved.clear());
    }

    @Test
    void invalidAndDuplicateTemplatesIdentifyTheirRows() throws Exception {
        var config = RiptideTestFixtures.config();
        var template = config.getTemplates().getFirst();
        var source = RiptideTestFixtures.defaults();
        var malformed = template.serialize();
        var building =
                new HashMap<>(RiptideHitwCatalog.templates().getFirst().blueprint().serialize());
        building.put("floor", java.util.Arrays.asList("STONE", null));
        malformed.put("building", building);
        source.set("course.pool", List.of(malformed, template.serialize(), template.serialize()));
        config.loadFromConfiguration(source);
        assertTrue(
                config.getRejectedSettings()
                        .containsAll(List.of("course.pool[0]", "course.pool[2].id")));
    }

    @Test
    void reloadingReplacesEditedTemplates() throws Exception {
        var config = RiptideTestFixtures.config();
        var changed = RiptideLevelTemplate.create("replacement", RiptideLevelType.MATH);
        config.setTemplates(List.of(changed));
        assertEquals(List.of(changed), config.getTemplates());
        config.loadFromConfiguration(RiptideTestFixtures.defaults());
        assertFalse(config.getTemplates().contains(changed));
    }

    @Test
    void invalidReplacementDoesNotPoisonTheLastValidPool() throws Exception {
        var config = RiptideTestFixtures.config();
        var before = config.getTemplates();
        assertThrows(
                IllegalArgumentException.class,
                () -> config.setTemplates(List.of(before.getFirst(), before.getFirst())));
        assertEquals(before, config.getTemplates());
    }

    @Test
    void reportsIncompleteLayoutAndBothMissingSnapshots() throws Exception {
        var config = RiptideTestFixtures.config();
        var yaml = RiptideTestFixtures.defaults();
        yaml.set("start-point", null);
        yaml.set("course.layout.minimum-length", null);
        yaml.set("course.layout.maximum-length", "invalid");
        config.loadFromConfiguration(yaml);
        assertTrue(
                config.getRejectedSettings()
                        .containsAll(
                                List.of(
                                        "start-point",
                                        "course.layout.minimum-length",
                                        "course.layout.maximum-length")));
        assertNull(config.getAreaPos1());
        assertNull(config.getAreaPos2());
        assertEquals(
                config.settingsError(),
                assertThrows(IllegalArgumentException.class, config::resolveGenerationGeometry)
                        .getMessage());
        yaml = RiptideTestFixtures.defaults();
        yaml.set("start-point", Map.of("x", 0, "y", 1, "z", 2, "yaw", 45, "pitch", 1));
        yaml.set("course.layout.maximum-length", 600);
        config.loadFromConfiguration(yaml);
        assertTrue(
                config.getRejectedSettings()
                        .containsAll(
                                List.of(
                                        "start-point.yaw",
                                        "start-point.pitch",
                                        "course.finish-platform.building",
                                        "course.finish-platform.background")));
        config.loadFromConfiguration(RiptideTestFixtures.defaults());
        assertTrue(config.getRejectedSettings().isEmpty());
        assertNull(config.getFinishPlatform());
    }

    @Nested
    class RuntimeWorldAndGeometryCases {
        @Test
        void rawYamlLoadedBeforeDraftWorldBindsWhenWorldBecomesAvailable() throws Exception {
            var c = RiptideTestFixtures.config();
            var world = c.getStartPoint().getWorld();
            var loadedWorld = new java.util.concurrent.atomic.AtomicReference<org.bukkit.World>();
            var server =
                    java.lang.reflect.Proxy.newProxyInstance(
                            org.bukkit.Server.class.getClassLoader(),
                            new Class<?>[] {org.bukkit.Server.class},
                            (proxy, method, args) -> {
                                if (method.getName().equals("getWorld")) return loadedWorld.get();
                                throw new UnsupportedOperationException(method.getName());
                            });
            var pluginField =
                    ink.ziip.championshipscore.core.config.BaseConfigurationFile.class
                            .getDeclaredField("plugin");
            pluginField.setAccessible(true);
            var serverField = org.bukkit.plugin.java.JavaPlugin.class.getDeclaredField("server");
            serverField.setAccessible(true);
            serverField.set(pluginField.get(c), server);
            var yaml = RiptideTestFixtures.defaults();
            c.bindActiveRuntimeWorld(world.getName());
            ink.ziip.championshipscore.support.TestObjects.set(c, "configuration", yaml);
            c.loadFromConfiguration(yaml);
            assertEquals(80D, c.getStartPoint().getY());
            assertNull(c.getStartPoint().getWorld());
            assertNull(c.resolveGeometry().centerAt(0).getWorld());
            assertFalse(yaml.contains("start-point.world"));
            loadedWorld.set(world);
            var geometry = c.resolveGeometry();
            assertSame(world, c.getStartPoint().getWorld());
            assertEquals(500, geometry.totalSteps());
            assertEquals(80D, geometry.centerAt(0).getY());
            assertEquals(80D, geometry.centerAt(500).getY());

            loadedWorld.set(null);
            assertNull(c.resolveGeometry().centerAt(0).getWorld());
        }

        @Test
        void clearingRuntimeWorldDoesNotReloadAndEraseNewMapNameOrEdits() throws Exception {
            var c = RiptideTestFixtures.config();
            var field =
                    ink.ziip.championshipscore.core.config.BaseConfigurationFile.class
                            .getDeclaredField("configuration");
            field.setAccessible(true);
            field.set(c, new YamlConfiguration());
            c.setAreaName("my-new-map");
            c.setMathCount(4);
            var pool = c.getTemplates();
            c.bindActiveRuntimeWorld("");
            assertEquals("my-new-map", c.getAreaName());
            assertEquals(4, c.getMathCount());
            assertEquals(pool, c.getTemplates());
            assertEquals(-110.5, c.getStartPoint().getZ());
            assertEquals(330, c.getTimer());
        }
    }
}
