package ink.ziip.championshipscore.games.iamnotarobot;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.support.TestObjects;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

class RobotManagerTest {
    private TestPlugin plugin(Path folder) throws Exception {
        var plugin = TestObjects.allocate(TestPlugin.class);
        TestObjects.set(plugin, "dataFolder", folder.toFile());
        TestObjects.set(plugin, "classLoader", getClass().getClassLoader());
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        TestObjects.set(plugin, "logger", logger);
        return plugin;
    }

    @Test
    void blankDraftHasNoCourse(@TempDir Path folder) throws Exception {
        var map = new RobotConfig(plugin(folder), "trial");
        assertTrue(map.createTemplateDraft(folder.resolve("map.yml"), folder.resolve("assets")));
        assertNotNull(map.settingsError());
        assertNull(map.getCourse());
        assertEquals(
                map.getLatestVersion(), map.getConfiguration().getInt("dont-edit-this.version"));
    }

    @Test
    void rejectsOtherVersionsBeforeLoadingWorldOrReplacingMap(@TempDir Path folder)
            throws Exception {
        var plugin = plugin(folder);
        TestObjects.set(
                plugin,
                "server",
                TestObjects.proxy(
                        Server.class,
                        (p, m, a) ->
                                fail("Rejected maps must not look up worlds: " + m.getName())));
        var manager = new RobotManager(plugin);
        var worlds = new WorldManager(plugin);
        TestObjects.set(plugin, "worldManager", worlds);
        var file =
                worlds.templates()
                        .draftConfigFile(new MapTemplateId(GameTypeEnum.IAmNotARobot, "trial"));
        Files.createDirectories(file.getParent());
        var rejected = new ArrayList<>(List.of("", "20.5", "4294967316"));
        int latest = new RobotConfig(plugin, "trial").getLatestVersion();
        for (int version = 0; version <= latest + 1; version++)
            if (version != latest) rejected.add(Integer.toString(version));
        for (String version : rejected) {
            String original =
                    (version.isEmpty() ? "" : "dont-edit-this:\n  version: " + version + "\n")
                            + "name: trial\n";
            Files.writeString(file, original);
            assertFalse(
                    new RobotConfig(plugin, "trial")
                            .initializeTemplateConfiguration(file, file.resolveSibling("assets")),
                    version);
            assertFalse(manager.loadAreaAfterRename("trial", "robot_trial"));
            assertFalse(manager.addArea("trial", "robot_trial"));
            assertEquals(original, Files.readString(file));
        }
    }

    @Test
    void wrongTypesRejectOnlyTheAffectedDefinitionsAndReportTheirKeys(@TempDir Path folder)
            throws Exception {
        var plugin = plugin(folder);
        TestObjects.set(plugin, "server", TestObjects.proxy(Server.class, (p, m, a) -> null));
        var worlds = new WorldManager(plugin);
        TestObjects.set(plugin, "worldManager", worlds);
        var failures = new ArrayList<String>();
        plugin.getLogger()
                .setFilter(
                        record -> {
                            if (record.getThrown() != null)
                                failures.add(record.getThrown().getMessage());
                            return false;
                        });

        var invalid =
                Map.of(
                        "replication.count",
                        "many",
                        "timer",
                        1.5,
                        "spawns.introduction",
                        "missing",
                        "course.joint.button",
                        Map.of("x", "broken", "y", 2, "z", 50, "yaw", 0, "pitch", 0));
        int index = 0;
        for (var entry : invalid.entrySet()) {
            var name = "broken" + index++;
            var doc = CourseFixture.yaml();
            doc.set("name", name);
            doc.set(entry.getKey(), entry.getValue());
            doc.save(
                    worlds.templates()
                            .draftConfigFile(new MapTemplateId(GameTypeEnum.IAmNotARobot, name))
                            .toFile());
        }
        CourseFixture.yaml()
                .save(
                        worlds.templates()
                                .draftConfigFile(
                                        new MapTemplateId(GameTypeEnum.IAmNotARobot, "venue"))
                                .toFile());

        var manager = new RobotManager(plugin);
        manager.load();
        assertEquals(List.of("venue"), manager.getAreaNameList());
        assertTrue(manager.getMapConfig("venue").isPrepareReady());
        for (var key : invalid.keySet())
            assertTrue(
                    failures.stream().anyMatch(message -> message.contains(key)),
                    failures::toString);
    }

    @Test
    void incompleteMapKeepsItsNameAndReportsAllKeysOnce(@TempDir Path folder) throws Exception {
        var plugin = plugin(folder);
        var warnings = new ArrayList<String>();
        TestObjects.set(plugin, "server", TestObjects.proxy(Server.class, (p, m, a) -> null));
        plugin.getLogger()
                .setFilter(
                        record -> {
                            warnings.add(record.getMessage());
                            return false;
                        });
        var worlds = new WorldManager(plugin);
        TestObjects.set(plugin, "worldManager", worlds);
        var file =
                worlds.templates()
                        .draftConfigFile(new MapTemplateId(GameTypeEnum.IAmNotARobot, "venue"));
        Files.createDirectories(file.getParent());
        var doc =
                YamlConfiguration.loadConfiguration(
                        new StringReader(CourseFixture.yaml().saveToString()));
        doc.set("replication.step.x", 1);
        doc.set("course.joint.title", null);
        doc.set("course.warehouse.racks", List.of());
        doc.set("course.slider.area.max.y", -2);
        doc.set("course.sprint.finish-z", 1000);
        doc.set("course.joint.button.yaw", 45);
        doc.set("replication.count", 0);
        doc.set("timer", 901);
        doc.set("spawns.introduction", CourseFixture.point(0, 999, 0, 0));
        doc.set("spawns.spectator.x", 999);
        doc.save(file.toFile());
        var original = Files.readString(file);
        var manager = new RobotManager(plugin);
        manager.load();
        var config = manager.getMapConfig("venue");
        assertNotNull(config, warnings::toString);
        assertFalse(config.isPrepareReady());
        assertEquals(0, manager.getArea("venue").subArenaCount());
        assertEquals(List.of(config.settingsError()), warnings);
        for (String key :
                List.of(
                        "venue",
                        "spawns.spectator",
                        "replication.step",
                        "replication.count",
                        "timer",
                        "spawns.introduction",
                        "course.joint.title",
                        "course.joint.button",
                        "course.warehouse.racks",
                        "course.slider.area",
                        "course.sprint.finish-z"))
            assertTrue(warnings.getFirst().contains(key), warnings::toString);
        assertEquals(original, Files.readString(file));
    }

    @Test
    void invalidLayoutCannotBeSavedAsReadyAndRepairsRebuildTheCourse(@TempDir Path folder)
            throws Exception {
        var config = new RobotConfig(plugin(folder), "venue");
        var doc = CourseFixture.yaml();
        var path = folder.resolve("map.yml");
        doc.save(path.toFile());
        assertTrue(config.initializeTemplateConfiguration(path, folder.resolve("assets")));
        assertTrue(config.isPrepareReady());
        var file = config.getConfiguration();
        file.set("course.warehouse.partitions-x", List.of(20, -2));
        file.set("course.joint.white-load", CourseFixture.point(2, 2, 60, 90));
        file.set("course.slider.stations", List.of());
        var spawns = new ArrayList<>(file.getMapList("course.sprint.spawns"));
        spawns.set(0, CourseFixture.point(999, 1, 143, 0));
        file.set("course.sprint.spawns", spawns);
        assertTrue(config.saveOptions());
        assertFalse(config.isPrepareReady());
        for (var key :
                List.of(
                        "warehouse.partitions-x",
                        "joint.white-load",
                        "slider.stations",
                        "sprint.spawns[0]"))
            assertTrue(config.settingsError().contains("course." + key), config::settingsError);
        file.set("course", doc.get("course"));
        assertTrue(config.saveOptions());
        assertNull(config.settingsError());
        assertTrue(config.isPrepareReady());
    }

    @Test
    void parkIsRequiredAndMustJoinBothGates(@TempDir Path folder) throws Exception {
        var config = new RobotConfig(plugin(folder), "venue");
        var doc = CourseFixture.yaml();
        doc.set("course.park", null);
        config.loadFromConfiguration(doc);
        assertEquals(List.of("course.park"), config.getRejectedSettings());
        for (var change :
                Map.of(
                                "park.area.min.z",
                                82,
                                "park.exit.min.x",
                                -12,
                                "park.exit.max.z",
                                142,
                                "sprint.area.min.z",
                                141)
                        .entrySet()) {
            doc =
                    YamlConfiguration.loadConfiguration(
                            new StringReader(CourseFixture.yaml().saveToString()));
            String key = "course." + change.getKey();
            doc.set(key, change.getValue());
            config.loadFromConfiguration(doc);
            assertNull(config.getCourse());
            assertTrue(
                    config.getRejectedSettings().stream().anyMatch(key::startsWith),
                    config::settingsError);
        }
        doc = CourseFixture.yaml();
        var spawns = new ArrayList<>(doc.getMapList("course.park.spawns"));
        spawns.set(0, CourseFixture.point(7.5, 1, 141.5, 0));
        doc.set("course.park.spawns", spawns);
        config.loadFromConfiguration(doc);
        assertTrue(
                config.getRejectedSettings().stream()
                        .anyMatch(key -> key.startsWith("course.park.spawns")),
                config::settingsError);
    }

    @Test
    void missingSettingsDoNotEraseConfiguredLaneNumbers(@TempDir Path folder) throws Exception {
        var plugin = plugin(folder);
        TestObjects.set(plugin, "server", TestObjects.proxy(Server.class, (p, m, a) -> null));
        var doc = CourseFixture.yaml();
        doc.set("course", null);
        var config = new RobotConfig(plugin, "incomplete");
        config.loadFromConfiguration(doc);
        assertEquals(List.of("course"), config.getRejectedSettings());
        var slot = new RobotManager(plugin).createSlot(config);
        assertEquals(1, slot.subArenaCount());
        assertNull(config.getAreaPos1());
        assertFalse(config.isPrepareReady());
        assertFalse(slot.tryStartGame(List.of(), List.of()));
    }

    @Test
    void independentCoursesSurviveRuntimeTranslation(@TempDir Path folder) throws Exception {
        var first = new RobotConfig(plugin(folder), "one");
        var second = new RobotConfig(plugin(folder), "two");
        var doc =
                YamlConfiguration.loadConfiguration(
                        new StringReader(CourseFixture.yaml().saveToString()));
        doc.set("replication.count", 2);
        first.loadFromConfiguration(doc);
        assertTrue(first.isPrepareReady());
        doc.set("course.joint.button", CourseFixture.point(15, 3, 45, 180));
        doc.set("replication.step.x", 150);
        second.loadFromConfiguration(doc);
        assertTrue(second.isPrepareReady());
        assertTrue(first.getCourse().joint().button().contains(10, 2, 50));
        assertFalse(second.getCourse().joint().button().contains(10, 2, 50));
        assertTrue(second.getCourse().joint().button().contains(15, 3, 45));
        var view = (RobotConfig) first.runtimeView("inst", 65, -23);
        assertEquals(new Vector(-58, 0, -23), view.laneDelta(1));
        assertEquals(new Vector(150, 0, 0), second.laneDelta(1));
        assertSame(first.getCourse(), view.getCourse());
        assertThrows(UnsupportedOperationException.class, () -> first.getCourse().tracks().clear());
        doc.set("course.sprint.area.min.z", 80);
        second.loadFromConfiguration(doc);
        assertFalse(second.isPrepareReady());
        assertTrue(second.settingsError().contains("course.sprint.area"));
        assertTrue(first.isPrepareReady());
    }
}
