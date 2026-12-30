package ink.ziip.championshipscore.games.frostbiteconquest.mechanics;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.games.frostbiteconquest.ConquestManager;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.presentation.ConquestFloorPlan;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.stream.IntStream;

class ConquestOffsetTest {
    private static YamlConfiguration map() {
        var yaml = BundledYaml.load("frostbite-conquest/map.yml");
        yaml.set("prepare.published", true);
        yaml.set("prepare.dirty", false);
        yaml.set("bounds.min", Map.of("x", 10, "y", 0, "z", -20));
        yaml.set("bounds.max", Map.of("x", 100, "y", 30, "z", 20));
        var points =
                IntStream.range(0, 16)
                        .mapToObj(i -> Map.of("x", 20 + i, "y", 12, "z", 5, "yaw", 0, "pitch", 0))
                        .toList();
        yaml.set("spawns.spectator", points.getFirst());
        yaml.set("spawn-points", points);
        yaml.set("objectives", points.subList(0, 14));
        yaml.set("supply-points", points);
        yaml.set("item-points", points.subList(0, 2));
        return yaml;
    }

    private static List<?> spans(int start, int end) {
        return IntStream.range(start, end)
                .mapToObj(
                        i ->
                                Map.of(
                                        "min", Map.of("x", 15 + 6 * i, "y", 11, "z", -3),
                                        "max", Map.of("x", 17 + 6 * i, "y", 11, "z", 3)))
                .toList();
    }

    private static YamlConfiguration worksMap() {
        var yaml = map();
        yaml.set("works.water-y", 5.3);
        yaml.set("works.bridges", spans(0, 4));
        yaml.set("works.gangways", spans(4, 12));
        return yaml;
    }

    @Test
    void offsetAppliesToBothWorksAndToHalfField() throws Exception {
        var config = new ConquestConfig(allocate(TestPlugin.class), "test");
        config.restoreRuntimeConfiguration(worksMap().saveToString());
        assertTrue(config.isPrepareReady());
        var view = (ConquestConfig) config.runtimeView("round", 1024, -512);
        var works = new ConquestWorks(null, view);
        for (int i = 0; i < 12; i++) {
            int x = 15 + 6 * i;
            assertTrue(works.engineeringColumn(x + 1024 - 1, -512 + 5));
            assertTrue(works.engineeringColumn(x + 1024 + 3, -512 - 5));
            assertFalse(works.engineeringColumn(x + 1024, -512 + 6));
            assertFalse(works.engineeringColumn(x, 0));
        }
        assertEquals(1079, new ConquestFloorPlan.Projection(view.getBounds()).middleX());
        assertEquals(5.3, works.waterY());
        assertTrue(works.blocksSpawnfire(new Location(null, 0, 5.9, 0)));
        assertFalse(works.blocksSpawnfire(new Location(null, 0, 6, 0)));
    }

    @Test
    void objectivesTacticalSuppliesAndWorksAreRequiredOnEveryMap() throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "logger", mock(Logger.class));
        var config = new ConquestConfig(plugin, "test");
        var yaml = worksMap();
        yaml.set("objectives", yaml.getList("objectives").subList(0, 13));
        config.restoreRuntimeConfiguration(yaml.saveToString());
        assertEquals(List.of("objectives"), config.getRejectedSettings());
        assertFalse(config.isPrepareReady());
        yaml = worksMap();
        yaml.set("works", null);
        yaml.set("item-points", null);
        config.restoreRuntimeConfiguration(yaml.saveToString());
        assertEquals(List.of("item-points", "works"), config.getRejectedSettings());
        assertFalse(config.isPrepareReady());
        config.restoreRuntimeConfiguration(worksMap().saveToString());
        assertTrue(config.isPrepareReady());
    }

    @Test
    void partialWorksKeepMapRegisteredAndReportAllKeysOnce(@TempDir Path folder) throws Exception {
        var plugin = allocate(TestPlugin.class);
        var logger = mock(Logger.class);
        set(plugin, "logger", logger);
        set(plugin, "dataFolder", folder.toFile());
        set(plugin, "classLoader", getClass().getClassLoader());
        set(plugin, "server", mock(Server.class));
        var worlds = new WorldManager(plugin);
        set(plugin, "worldManager", worlds);
        var file =
                worlds.templates()
                        .draftConfigFile(
                                new MapTemplateId(GameTypeEnum.FrostbiteConquest, "broken"));
        Files.createDirectories(file.getParent());
        var yaml = worksMap();
        yaml.set("works.water-y", "bad");
        yaml.set("works.bridges", List.of(Map.of()));
        yaml.set("works.gangways", List.of());
        String original = yaml.saveToString();
        Files.writeString(file, original);
        var manager = new ConquestManager(plugin);
        manager.load();
        assertEquals(List.of("broken"), manager.getAreaNameList());
        var config = manager.getArea("broken").getGameConfig();
        assertFalse(config.isPrepareReady());
        assertEquals(original, Files.readString(file));
        verify(logger).severe(anyString());
        verify(logger).severe(config.settingsError());
        for (String key :
                List.of(
                        "broken",
                        "works.water-y",
                        "works.bridges[0].min",
                        "works.bridges[0].max",
                        "works.gangways")) assertTrue(config.settingsError().contains(key));
    }

    @Test
    void overlappingSpansAndSubmergedDeckAreRejected() throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "logger", mock(Logger.class));
        var config = new ConquestConfig(plugin, "overlap");
        var yaml = worksMap();
        yaml.set("works.gangways", spans(0, 8));
        yaml.set("works.water-y", 12);
        config.restoreRuntimeConfiguration(yaml.saveToString());
        assertFalse(config.isPrepareReady());
        assertTrue(
                config.getRejectedSettings()
                        .containsAll(List.of("works.gangways[0]", "works.water-y")));
    }

    @Test
    void emptyStoreLoadsWithoutCreatingAMap(@TempDir Path folder) throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", folder.toFile());
        set(plugin, "worldManager", new WorldManager(plugin));
        var manager = new ConquestManager(plugin);
        manager.load();
        assertTrue(manager.getAreaNameList().isEmpty());
        try (var files = Files.walk(folder)) {
            assertTrue(files.noneMatch(Files::isRegularFile));
        }
    }
}
