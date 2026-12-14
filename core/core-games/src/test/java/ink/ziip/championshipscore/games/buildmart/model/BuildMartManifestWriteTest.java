package ink.ziip.championshipscore.games.buildmart.model;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.nio.file.attribute.FileTime;

class BuildMartManifestWriteTest {
    @Test
    void unchangedManifestPreservesTimestampAndBytes(@TempDir Path folder) throws Exception {
        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        set(plugin, "dataFolder", folder.toFile());
        var config = new BuildMartConfig(plugin, "area");
        config.setAreaName("area");
        assertTrue(BuildMartMaterialManifest.write(plugin, config));
        Path file = config.getMaterialManifestFile().toPath();
        var first = Files.readAllBytes(file);
        Files.setLastModifiedTime(file, FileTime.fromMillis(100000));
        var original = Files.getLastModifiedTime(file);
        assertTrue(BuildMartMaterialManifest.write(plugin, config));
        assertEquals(original, Files.getLastModifiedTime(file));
        assertArrayEquals(first, Files.readAllBytes(file));
        Files.writeString(file, "# changed\n", StandardOpenOption.APPEND);
        assertTrue(BuildMartMaterialManifest.write(plugin, config));
        assertNotEquals(original, Files.getLastModifiedTime(file));
    }
}
