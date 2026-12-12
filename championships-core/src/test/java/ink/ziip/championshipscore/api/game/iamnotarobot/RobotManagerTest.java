package ink.ziip.championshipscore.api.game.iamnotarobot;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.support.TestObjects;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

class RobotManagerTest {
    private ChampionshipsCore plugin(Path folder) throws Exception {
        var plugin = TestObjects.allocate(ChampionshipsCore.class);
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
        var manager = new RobotManager(plugin);
        var file = folder.resolve(new RobotConfig(plugin, "verification").getFileName());
        Files.createDirectories(file.getParent());
        for (int version :
                new int[] {
                    0, 1, 15, 18, RobotConfig.MAP_VERSION - 1, RobotConfig.MAP_VERSION + 1
                }) {
            String original =
                    "dont-edit-this:\n  version: " + version + "\nworld-name: robot_verification\n";
            Files.writeString(file, original);
            assertFalse(manager.loadAreaAfterRename("verification", "robot_verification"));
            assertFalse(manager.addArea("verification", "robot_verification"));
            assertEquals(original, Files.readString(file));
        }
    }

    @Test
    void reportsTheEffectiveWorldSettingOnceIncludingPositiveLegacyIntervals() {
        String setting =
                "maps.item-frame-cursor-update-interval in"
                        + " world/dimensions/minecraft/robot_verification/paper-world.yml";
        var records = new ArrayList<LogRecord>();
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(
                new Handler() {
                    public void publish(LogRecord record) {
                        records.add(record);
                    }

                    public void flush() {}

                    public void close() {}
                });
        for (int interval : new int[] {-1, 0, 1, 10, 1200}) {
            records.clear();
            RobotManager.logMapInterval(logger, setting, interval);
            assertEquals(1, records.size());
            var record = records.getFirst();
            assertEquals(interval > 0 ? Level.WARNING : Level.INFO, record.getLevel());
            assertTrue(record.getMessage().contains(setting));
            assertTrue(record.getMessage().contains(interval + " ticks"));
            assertTrue(
                    record.getMessage()
                            .contains(interval > 0 ? "recommended: 0" : "poll disabled"));
        }
    }
}
