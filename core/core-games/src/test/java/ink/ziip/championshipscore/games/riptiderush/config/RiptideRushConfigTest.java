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
    void repeatedReadsReuseImmutableTemplatesAndCallerEditsCannotChangeThePool() throws Exception {
        var config = RiptideTestFixtures.config();
        var template = RiptideHitwCatalog.templates().getFirst();
        var row = new HashMap<>(template.serialize());
        var building = new HashMap<>(template.blueprint().serialize());
        row.put("building", building);
        var input = new ArrayList<>(List.of(row));
        config.setPool(new ArrayList<>(input));
        var resolved = config.resolvePool();
        row.put("enabled", false);
        building.put("schematic", "invalid");
        input.clear();
        assertSame(resolved, config.resolvePool());
        assertEquals(List.of(template), resolved);
        assertThrows(UnsupportedOperationException.class, () -> resolved.clear());
        assertThrows(UnsupportedOperationException.class, () -> config.getPool().clear());
        assertThrows(
                UnsupportedOperationException.class,
                () -> config.getPool().getFirst().put("enabled", false));
        assertThrows(
                UnsupportedOperationException.class,
                () -> ((Map<?, ?>) config.getPool().getFirst().get("building")).clear());
    }

    @Test
    void editsReloadsAndReflectiveRollbackInvalidateParsedPool() throws Exception {
        var config = RiptideTestFixtures.config();
        var before = config.resolvePool();
        var savedRows = config.getPool();
        var changed = RiptideLevelTemplate.create("replacement", RiptideLevelType.MATH);
        config.setTemplates(List.of(changed));
        assertEquals(List.of(changed), config.resolvePool());
        assertNotSame(before, config.resolvePool());
        var field = RiptideRushConfig.class.getDeclaredField("pool");
        field.setAccessible(true);
        field.set(config, savedRows);
        assertEquals(before, config.resolvePool());
        var yaml = RiptideTestFixtures.defaults();
        yaml.set("course.pool", List.of(changed.serialize()));
        config.loadFromConfiguration(yaml);
        assertEquals(List.of(changed), config.resolvePool());
        assertSame(config.resolvePool(), config.resolvePool());
    }

    @Test
    void invalidReplacementDoesNotPoisonTheLastValidPool() throws Exception {
        var config = RiptideTestFixtures.config();
        var before = config.resolvePool();
        assertThrows(
                IllegalArgumentException.class,
                () -> config.setTemplates(List.of(before.getFirst(), before.getFirst())));
        assertSame(before, config.resolvePool());
        assertThrows(
                IllegalArgumentException.class,
                () -> config.setPool(List.of(Map.of("id", "invalid"))));
        assertSame(before, config.resolvePool());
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
            var yaml = new YamlConfiguration();
            try (var reader =
                    new java.io.InputStreamReader(
                            getClass().getResourceAsStream("/riptiderush/map.yml"),
                            java.nio.charset.StandardCharsets.UTF_8)) {
                yaml.load(reader);
            }
            c.bindActiveRuntimeWorld(world.getName());
            yaml.set("start-point.y", 80D);
            yaml.set("finish-point.y", 79.628D);
            ink.ziip.championshipscore.support.TestObjects.set(c, "configuration", yaml);
            c.loadFromConfiguration(yaml);
            assertEquals(80D, c.getStartPoint().getY());
            assertEquals(80D, c.getFinishPoint().getY());
            assertNull(c.getStartPoint().getWorld());
            assertNull(c.getFinishPoint().getWorld());
            assertNull(c.resolveGeometry().centerAt(0).getWorld());
            assertFalse(yaml.contains("start-point.world"));
            assertFalse(yaml.contains("finish-point.world"));
            loadedWorld.set(world);
            var geometry = c.resolveGeometry();
            assertSame(world, c.getStartPoint().getWorld());
            assertSame(world, c.getFinishPoint().getWorld());
            assertEquals(500, geometry.totalSteps());
            assertEquals(80D, geometry.centerAt(0).getY());
            assertEquals(80D, geometry.centerAt(500).getY());

            loadedWorld.set(null);
            assertNull(c.resolveGeometry().centerAt(0).getWorld());
        }

        @Test
        void inMemoryGeometryRejectsMismatchedY() throws Exception {
            var c = RiptideTestFixtures.config();
            var finish = c.getFinishPoint();
            finish.setY(81);
            c.setFinishPoint(finish);
            assertThrows(IllegalArgumentException.class, c::resolveGeometry);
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
            var pool = c.resolvePool();
            c.bindActiveRuntimeWorld("");
            assertEquals("my-new-map", c.getAreaName());
            assertEquals(4, c.getMathCount());
            assertEquals(pool, c.resolvePool());
            assertEquals(-110.5, c.getStartPoint().getZ());
            assertEquals(389.5, c.getFinishPoint().getZ());
            assertEquals(330, c.getTimer());
        }
    }
}
