package ink.ziip.championshipscore.games.iamnotarobot;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.support.TestObjects;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Server;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
    void acceptsBundledMap(@TempDir Path folder) throws Exception {
        var map = new RobotConfig(plugin(folder), "verification");
        assertTrue(map.initializeConfigurationChecked(folder));
        assertTrue(map.validSettings());
        assertEquals(
                RobotConfig.MAP_VERSION, map.getConfiguration().getInt("dont-edit-this.version"));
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
                        .draftConfigFile(
                                new MapTemplateId(GameTypeEnum.IAmNotARobot, "verification"));
        Files.createDirectories(file.getParent());
        var rejected = new ArrayList<>(List.of("", "20.5", "4294967316"));
        for (int version = 0; version <= RobotConfig.MAP_VERSION + 1; version++)
            if (version != RobotConfig.MAP_VERSION) rejected.add(Integer.toString(version));
        for (String version : rejected) {
            String original =
                    (version.isEmpty() ? "" : "dont-edit-this:\n  version: " + version + "\n")
                            + "name: verification\n";
            Files.writeString(file, original);
            assertFalse(
                    new RobotConfig(plugin, "verification")
                            .initializeTemplateConfiguration(file, file.resolveSibling("assets")),
                    version);
            assertFalse(manager.loadAreaAfterRename("verification", "robot_verification"));
            assertFalse(manager.addArea("verification", "robot_verification"));
            assertEquals(original, Files.readString(file));
        }
    }
}
