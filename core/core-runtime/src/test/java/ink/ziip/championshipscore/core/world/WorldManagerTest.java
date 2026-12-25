package ink.ziip.championshipscore.core.world;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.logging.Logger;

class WorldManagerTest {
    @Test
    void deletesOnlyTheUnlinkedWorldAndNeverTraversesLinks(@TempDir Path root) throws Exception {
        var plugin = allocate(TestPlugin.class);
        Path data = Files.createDirectory(root.resolve("data"));
        set(plugin, "dataFolder", data.toFile());
        var worlds = new WorldManager(plugin);
        Path main = Files.createDirectory(root.resolve("main"));
        set(worlds, "dimensions", root.toFile());
        set(worlds, "mainFolder", main.toFile());
        Path external = Files.createDirectory(root.resolve("external"));
        Path protectedFile = Files.writeString(external.resolve("keep"), "unchanged");
        Path world = Files.createDirectory(root.resolve("arena"));
        Files.createSymbolicLink(world.resolve("link"), external);
        Path alias = Files.createSymbolicLink(root.resolve("alias"), external);
        assertFalse(worlds.deleteWorldFiles(alias.toFile()));
        assertTrue(Files.isSymbolicLink(alias));
        assertFalse(worlds.deleteWorldFiles(main.toFile()));
        assertFalse(worlds.deleteWorldFiles(data.toFile()));
        Files.createSymbolicLink(data.resolve("templates"), external);
        assertFalse(worlds.deleteWorldFiles(external.toFile()));
        assertFalse(worlds.deleteWorldFiles(world.resolve("../external").toFile()));
        assertFalse(
                worlds.deleteWorldFiles(
                        Files.createDirectory(external.resolve("nested")).toFile()));
        assertTrue(worlds.deleteWorldFiles(world.toFile()));
        assertFalse(Files.exists(world));
        assertEquals("unchanged", Files.readString(protectedFile));
    }

    @Test
    void rejectsTraversalAndProtectsOfflineClonesAndRegisteredWorlds(@TempDir Path root)
            throws Exception {
        var worlds = new WorldManager(allocate(TestPlugin.class));
        set(worlds, "dimensions", root.toFile());
        for (String name : java.util.List.of("..", "../data", "a/b", "a\\b", "a b", "bingo_g4")) {
            assertFalse(WorldManager.isValidWorldName(name));
            assertThrows(IllegalArgumentException.class, () -> worlds.getWorldFolder(name));
        }
        for (String name :
                java.util.List.of("edit_a", "RT_b", "inst_c", "draft_d", "run_e", "standby_f"))
            assertTrue(worlds.isVirtualizationOwned(name));
        assertFalse(worlds.isVirtualizationOwned("Arena"));
        worlds.virtualization().register("arena", () -> true);
        assertTrue(worlds.isVirtualizationOwned("Arena"));
    }

    @Test
    void legacyAnvilStoresMountAtTheCustomDimensionRootOnlyInTheClone(@TempDir Path root)
            throws Exception {
        for (String dim : java.util.List.of("DIM1", "DIM-1")) {
            Path source = root.resolve("source" + dim);
            Path clone = root.resolve("clone" + dim);
            for (String store : java.util.List.of("region", "entities", "poi")) {
                Path directory = Files.createDirectories(source.resolve(dim).resolve(store));
                Files.writeString(directory.resolve("r.0.0.mca"), store);
            }
            EphemeralWorldClone.copyTemplate(source, clone, false);
            EphemeralWorldClone.prepareDimensionRoot(clone);
            EphemeralWorldClone.prepareDimensionRoot(clone);
            for (String store : java.util.List.of("region", "entities", "poi")) {
                assertEquals(store, Files.readString(clone.resolve(store).resolve("r.0.0.mca")));
                assertTrue(Files.exists(source.resolve(dim).resolve(store).resolve("r.0.0.mca")));
                assertFalse(Files.exists(clone.resolve(dim).resolve(store)));
            }
        }
    }

    @Test
    void conflictingStoreDoesNotPartiallyMoveLegacyChunks(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("DIM1/region"));
        Files.createDirectories(root.resolve("entities"));
        assertThrows(
                java.nio.file.FileAlreadyExistsException.class,
                () -> EphemeralWorldClone.prepareDimensionRoot(root));
        assertTrue(Files.isDirectory(root.resolve("DIM1/region")));
    }

    @Test
    void independentMountsDoNotReusePaperWorldIdentity(@TempDir Path root) throws Exception {
        var source = Files.createDirectory(root.resolve("template"));
        var data = Files.createDirectories(source.resolve("data/paper"));
        Files.writeString(data.resolve("metadata.dat"), "world UUID");
        Files.writeString(data.resolve("level_overrides.dat"), "settings");
        Files.writeString(data.resolve("persistent_data_container.dat"), "plugin data");
        Files.writeString(source.resolve("metadata.dat"), "unrelated");
        Files.writeString(source.resolve("uid.dat"), "legacy UUID");
        var clone = root.resolve("clone");
        var grid = root.resolve("grid");
        var workspace = root.resolve("workspace");
        EphemeralWorldClone.copyTemplate(source, clone, true);
        EphemeralWorldClone.copyMetadata(source, grid);
        var manager = new WorldManager(allocate(TestPlugin.class));
        assertTrue(manager.copyWorldFiles(source.toFile(), workspace.toFile()));
        for (var copy : java.util.List.of(clone, grid, workspace)) {
            assertFalse(Files.exists(copy.resolve("data/paper/metadata.dat")));
            assertFalse(Files.exists(copy.resolve("uid.dat")));
            assertEquals(
                    "settings", Files.readString(copy.resolve("data/paper/level_overrides.dat")));
            assertEquals(
                    "plugin data",
                    Files.readString(copy.resolve("data/paper/persistent_data_container.dat")));
            assertEquals("unrelated", Files.readString(copy.resolve("metadata.dat")));
        }
        assertEquals("world UUID", Files.readString(data.resolve("metadata.dat")));
    }

    @Test
    void repairsKeepOnlyTheNewestEightOriginalPaperConfigsPerWorld(@TempDir Path folder)
            throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", folder.toFile());
        set(plugin, "logger", Logger.getAnonymousLogger());
        var manager = new WorldManager(plugin);
        set(manager, "featureSeedReferenceLoaded", true);
        set(manager, "currentFeatureSeedKeys", Set.of("current"));
        var world = folder.resolve("maps/arena");
        var config = world.resolve("paper-world.yml");
        var region = Files.createDirectories(world.resolve("region")).resolve("r.0.0.mca");
        Files.writeString(region, "unchanged");
        var root = plugin.paths().worldRepairBackupsDir();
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
