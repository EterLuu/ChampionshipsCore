package ink.ziip.championshipscore.util.world;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.logging.Logger;

class WorldManagerTest {
    @Test
    void repairsKeepOnlyTheNewestEightOriginalPaperConfigsPerWorld(@TempDir Path folder)
            throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        set(plugin, "dataFolder", folder.toFile());
        set(plugin, "logger", Logger.getAnonymousLogger());
        var manager = new WorldManager(plugin);
        set(manager, "featureSeedReferenceLoaded", true);
        set(manager, "currentFeatureSeedKeys", Set.of("current"));
        var world = folder.resolve("maps/arena");
        var config = world.resolve("paper-world.yml");
        var region = Files.createDirectories(world.resolve("region")).resolve("r.0.0.mca");
        Files.writeString(region, "unchanged");
        var root = folder.resolve("world-repair-backups");
        var backups = Files.createDirectories(root.resolve("maps/arena"));
        var other = Files.writeString(backups.resolve("paper-world-notes.yml"), "keep");
        for (int i = 0; i < 10; i++) {
            Files.writeString(config, original(i));
            assertTrue(manager.repairPaperWorldConfiguration("arena", "maps", world.toFile()));
            assertFalse(Files.readString(config).contains("stale"));
        }
        assertEquals("unchanged", Files.readString(region));
        assertEquals("keep", Files.readString(other));
        try (var files = Files.walk(root)) {
            var saved =
                    files.filter(Files::isRegularFile)
                            .filter(path -> !path.equals(other))
                            .sorted()
                            .toList();
            assertEquals(8, saved.size());
            for (int i = 0; i < 8; i++) {
                assertEquals(backups, saved.get(i).getParent());
                assertTrue(
                        saved.get(i).getFileName().toString().matches("paper-world-[0-9]+[.]yml"));
                assertEquals(original(i + 2), Files.readString(saved.get(i)));
            }
        }
    }

    private static String original(int version) {
        return "# original " + version + "\nfeature-seeds:\n  features:\n    stale: 42\n";
    }
}
