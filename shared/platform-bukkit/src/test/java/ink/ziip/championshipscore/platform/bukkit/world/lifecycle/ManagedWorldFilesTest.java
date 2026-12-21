package ink.ziip.championshipscore.platform.bukkit.world.lifecycle;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class ManagedWorldFilesTest {
    @TempDir Path container;
    private Path root;
    private Path tasks;
    private ManagedWorldFiles files;

    @BeforeEach
    void setup() throws IOException {
        root = Files.createDirectories(container.resolve("world/dimensions/minecraft"));
        tasks = Files.createDirectories(container.resolve("plugins/Chunky/tasks"));
        files = new ManagedWorldFiles(root, container, container.resolve("plugins"));
    }

    private Path managed(Path parent, String name) throws IOException {
        var dir = Files.createDirectory(parent.resolve(name));
        Files.writeString(dir.resolve(ManagedWorldFiles.MARKER), name);
        return dir;
    }

    private Path task(String name) throws IOException {
        return Files.createFile(tasks.resolve(name + ".properties"));
    }

    @Test
    void allMarkersAreVerifiedBeforeAnyDeletion() throws Exception {
        var names = WorldTriad.names("bingo", 12);
        for (var n : names) Files.createFile(tasks.resolve(n + ".properties"));
        for (var n : names) Files.createDirectory(root.resolve(n));
        var other = Files.createDirectory(root.resolve("minehunt_g12"));
        for (var n : names) {
            assertThrows(IOException.class, () -> files.deleteManaged(names));
            assertTrue(Files.exists(root.resolve(names.getFirst())));
            assertTrue(Files.exists(tasks.resolve(names.getFirst() + ".properties")));
            Files.writeString(root.resolve(n).resolve(ManagedWorldFiles.MARKER), n);
        }
        Files.createSymbolicLink(root.resolve(names.getFirst()).resolve("link"), other);
        files.deleteManaged(names);
        assertTrue(Files.isDirectory(other));
        for (var n : names) {
            assertFalse(Files.exists(root.resolve(n)));
            assertFalse(Files.exists(tasks.resolve(n + ".properties")));
        }
    }

    @Test
    void recoversPartialGenerationsSynchronouslyInBothLayouts() throws IOException {
        var nether = managed(root, "bingo_g4_nether");
        var end = managed(container, "bingo_g123456789012345678_the_end");
        var overworld = managed(root, "bingo_g4");
        var first = task("bingo_g4_nether");
        var last = task("bingo_g123456789012345678_the_end");
        var orphan = task("bingo_g5_the_end");
        var active = task("bingo_g6");
        var other = task("minehunt_g7");
        var foreign = managed(root, "minehunt_g7");
        assertEquals(
                123456789012345678L, files.recoverCold("bingo", 9, "bingo_g6"::equals).counter());
        for (Path path : List.of(nether, end, overworld, first, last, orphan))
            assertTrue(Files.notExists(path), path.toString());
        for (Path path : List.of(active, other, foreign)) assertTrue(Files.exists(path));
        assertEquals(99, files.recoverCold("bingo", 99, "bingo_g6"::equals).counter());
    }

    @Test
    void anyLoadedSiblingProtectsTheGenerationAcrossRoots() throws IOException {
        var a = managed(root, "minehunt_g42_nether");
        var b = managed(container, "minehunt_g42");
        var task = task("minehunt_g42_nether");
        assertEquals(
                42, files.recoverCold("minehunt", 1, "minehunt_g42_the_end"::equals).counter());
        for (Path path : List.of(a, b)) assertTrue(Files.exists(path));
        assertTrue(Files.notExists(task));
    }

    @Test
    void onlyDeletesOwnedDimensionsAndExactTaskNames() throws IOException {
        var unmarked = Files.createDirectory(container.resolve("bingo_g11"));
        Files.createFile(unmarked.resolve("level.dat"));
        var mismatch = Files.createDirectory(root.resolve("bingo_g11_nether"));
        Files.writeString(mismatch.resolve(ManagedWorldFiles.MARKER), "wrong");
        var owned = managed(root, "bingo_g11_the_end");
        var a = task("bingo_g11");
        var b = task("bingo_g11_nether");
        for (String invalid :
                List.of(
                        "bingo_g01",
                        "bingo_g0",
                        "bingo_g2_nether_old",
                        "bingo_g1234567890123456789",
                        "overworld")) {
            managed(root, invalid);
            task(invalid);
        }
        assertEquals(11, files.recoverCold("bingo", 1, ignored -> false).counter());
        assertTrue(Files.notExists(owned));
        assertTrue(Files.notExists(a));
        assertTrue(Files.notExists(b));
        for (Path path : List.of(unmarked.resolve("level.dat"), mismatch))
            assertTrue(Files.exists(path));
        try (var paths = Files.list(tasks)) {
            assertEquals(5, paths.count());
        }
        try (var paths = Files.list(root)) {
            assertEquals(6, paths.count());
        }
    }

    @Test
    void rejectsLinkedWorldsMarkersAndTasks() throws IOException {
        var foreign = managed(container, "bingo_g1");
        Files.move(foreign, container.resolve("foreign"));
        var world =
                Files.createSymbolicLink(root.resolve("bingo_g1"), container.resolve("foreign"));
        var marker = Files.writeString(container.resolve("proof"), "bingo_g2");
        var link =
                Files.createSymbolicLink(
                        Files.createDirectory(root.resolve("bingo_g2"))
                                .resolve(ManagedWorldFiles.MARKER),
                        marker);
        var owned = managed(root, "bingo_g3");
        var task = Files.createSymbolicLink(tasks.resolve("bingo_g3.properties"), marker);
        var retained = task("bingo_g1");
        files.recoverCold("bingo", 1, ignored -> false);
        assertTrue(Files.notExists(owned));
        for (Path path : List.of(world, link, task)) assertTrue(Files.isSymbolicLink(path));
        assertTrue(Files.notExists(retained));
        assertEquals("bingo_g2", Files.readString(marker));
    }

    @Test
    void refusesLinkedAncestorDirectories() throws IOException {
        managed(root, "bingo_g8");
        task("bingo_g8");
        var world = container.resolve("world");
        var chunky = container.resolve("plugins/Chunky");
        for (Path path : List.of(world, chunky))
            Files.createSymbolicLink(
                    path, Files.move(path, path.resolveSibling("foreign-" + path.getFileName())));
        files.recoverCold("bingo", 1, ignored -> false);
        assertTrue(Files.isDirectory(root.resolve("bingo_g8")));
        assertTrue(Files.exists(tasks.resolve("bingo_g8.properties")));
    }

    private Path complete(long id) throws IOException {
        for (String name : WorldTriad.names("bingo", id)) {
            var dir = managed(root, name);
            Files.createFile(dir.resolve("level.dat"));
            Files.createFile(dir.resolve(".cc-structure-salt"));
        }
        return root.resolve("bingo_g" + id).resolve(ManagedWorldFiles.READY_MARKER);
    }

    @Test
    void keepsOnlyNewestCleanTriadAndClearsReceiptOnUse() throws IOException {
        var older = complete(9);
        files.writeReady("bingo", 9, 2, 4, 5, 6);
        var ready = complete(10);
        for (var name : WorldTriad.names("bingo", 10)) task(name);
        files.writeReady("bingo", 10, Long.MIN_VALUE, 384, 192, 0);
        assertEquals("1\nbingo_g10\n-9223372036854775808\n384\n192\n0\n", Files.readString(ready));
        try (var paths = Files.list(tasks)) {
            assertEquals(0, paths.count());
        }
        var leftover = task("bingo_g10_nether");
        var nested =
                Files.createFile(
                        Files.createDirectory(tasks.resolve("minecraft"))
                                .resolve("bingo_g10.properties"));
        var dirty = complete(11);
        var partial = managed(root, "bingo_g12_the_end");
        var shadow = managed(container, "bingo_g13");
        var result = files.recoverCold("bingo", 1, n -> false);
        assertEquals(13, result.counter());
        assertEquals(new CleanGeneration(10, Long.MIN_VALUE, 384, 192, 0), result.reusable());
        for (var path :
                List.of(older.getParent(), dirty.getParent(), partial, shadow, leftover, nested))
            assertTrue(Files.notExists(path));
        for (var name : WorldTriad.names("bingo", 10))
            assertTrue(Files.isDirectory(root.resolve(name)));
        files.clearReady("bingo", 10);
        assertTrue(Files.notExists(ready));
        assertNull(files.recoverCold("bingo", 13, n -> false).reusable());
        assertTrue(Files.notExists(ready.getParent()));
    }

    @Test
    void onlyTopsUpIncreasedRadiiAndKeepsWarmedMaximum() {
        var clean = new CleanGeneration(9, 3, 384, 192, 0);
        var unchanged = new WorldBorderSpec(6000, 2000, 4000, 384, 128, 0);
        assertEquals(new WorldBorderSpec(6000, 2000, 4000, 0, 0, 0), clean.remaining(unchanged));
        var change = new WorldBorderSpec(6000, 2000, 4000, 450, 128, 48);
        assertEquals(new WorldBorderSpec(6000, 2000, 4000, 450, 0, 48), clean.remaining(change));
        assertEquals(new CleanGeneration(9, 3, 450, 192, 48), clean.warmed(change));
    }

    @Test
    void rejectsInvalidReceiptsConflictsAndMissingFiles() throws IOException {
        for (var bad :
                List.of(
                        "2\nbingo_g1\n1\n0\n0\n0\n",
                        "1\nbingo_g2\n1\n0\n0\n0\n",
                        "1\nbingo_g1\n1\n0\n0\n0",
                        "1\nbingo_g1\n1\n0\n0\n0\n\n",
                        "1\nbingo_g1\n9223372036854775808\n0\n0\n0\n",
                        "1\nbingo_g1\n1\n0\n-1\n0\n",
                        "1\nbingo_g1\n1\n0\n2147483648\n0\n")) {
            Files.writeString(complete(1), bad);
            assertNull(files.recoverCold("bingo", 0, n -> false).reusable());
        }
        var marker = complete(2);
        files.writeReady("bingo", 2, 3, 4, 5, 6);
        Files.createDirectory(container.resolve("bingo_g2_nether"));
        assertNull(files.recoverCold("bingo", 0, n -> false).reusable());
        assertTrue(Files.notExists(marker));
        var ready = complete(3);
        var other = Files.writeString(container.resolve("foreign"), "1\nbingo_g3\n1\n0\n0\n0\n");
        Files.createSymbolicLink(ready, other);
        files.clearReady("bingo", 3);
        assertTrue(Files.isSymbolicLink(ready));
        assertThrows(IOException.class, () -> files.writeReady("bingo", 3, 1, 0, 0, 0));
        assertNull(files.recoverCold("bingo", 0, n -> false).reusable());
        assertTrue(Files.isRegularFile(other));
        complete(4);
        Files.delete(root.resolve("bingo_g4/level.dat"));
        assertThrows(IOException.class, () -> files.writeReady("bingo", 4, 1, 0, 0, 0));
        complete(5);
        files.writeReady("bingo", 5, 1, 0, 0, 0);
        Files.delete(root.resolve("bingo_g5_the_end/.cc-structure-salt"));
        assertNull(files.recoverCold("bingo", 0, n -> false).reusable());
    }

    @Test
    void requiresCompleteNativeStorageAfterFoliaShutdown() throws IOException {
        complete(5);
        for (String name : WorldTriad.names("bingo", 5)) {
            Path dir = root.resolve(name);
            Files.delete(dir.resolve("level.dat"));
            Files.createFile(
                    Files.createDirectories(dir.resolve("data/paper")).resolve("metadata.dat"));
            Files.createFile(
                    Files.createDirectories(dir.resolve("data/minecraft"))
                            .resolve("world_gen_settings.dat"));
        }
        files.writeReady("bingo", 5, 1, 0, 0, 0);
        assertNotNull(files.recoverCold("bingo", 0, n -> false).reusable());
        Files.delete(root.resolve("bingo_g5_nether/data/minecraft/world_gen_settings.dat"));
        assertNull(files.recoverCold("bingo", 0, n -> false).reusable());
    }
}
