package ink.ziip.championshipscore.worker.world;

import static ink.ziip.championshipscore.worker.world.WorkerWorldRetirement.MARKER;
import static ink.ziip.championshipscore.worker.world.WorkerWorldRetirement.RECEIPT;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

class WorkerWorldRetirementTest {
    @TempDir Path container;

    @Test
    void resumesInterruptedVersionOneHandoffThenDeletesOnlyTheMovedWorld() throws Exception {
        Path world = Files.createDirectory(container.resolve("bingo"));
        var retirement = new WorkerWorldRetirement(world);
        Path marker = container.resolve(MARKER);
        Path level = Files.createDirectories(world.resolve("level/region"));
        Files.writeString(level.resolve("data"), "region");
        Path foreign = Files.writeString(container.resolve("keep.txt"), "keep");
        Files.createSymbolicLink(level.resolve("external"), foreign);
        Path retired = retirement.prepare();
        String name = retired.getFileName().toString();
        assertEquals(
                "bingo.cc-reset-" + UUID.fromString(name.substring("bingo.cc-reset-".length())),
                name);
        assertEquals(List.of("1", "bingo", name), Files.readAllLines(marker));
        assertEquals(retired, retirement.prepare());
        Files.delete(marker);
        assertEquals(retired, new WorkerWorldRetirement(world).prepare());
        Files.move(world, retired);
        Files.delete(marker);
        Files.createDirectory(world);
        new WorkerWorldRetirement(world).clean(Logger.getAnonymousLogger());
        assertTrue(Files.isDirectory(world));
        assertEquals("keep", Files.readString(foreign));
        assertFalse(Files.exists(retired));
    }

    @Test
    void ignoresUnownedDirectoriesFilesAndSymlinks() throws Exception {
        Path world = Files.createDirectory(container.resolve("bingo"));
        var retirement = new WorkerWorldRetirement(world);
        Path existing = Files.writeString(container.resolve("bingo.cc-reset-keep"), "keep");
        Path unrelated = Files.createDirectory(candidate());
        Path damaged = Files.createDirectory(candidate());
        Files.writeString(damaged.resolve(RECEIPT), "unexpected");
        Path fake = Files.createDirectory(container.resolve("bingo.cc-reset-1-2-3-4-5"));
        Files.writeString(fake.resolve(RECEIPT), "1\nbingo\n" + fake.getFileName() + "\n");
        Path original = retirement.prepare();
        Path link = Files.createSymbolicLink(original, world);
        Path copied = Files.createDirectory(candidate());
        Files.copy(world.resolve(RECEIPT), copied.resolve(RECEIPT));
        Path linked = Files.createDirectory(candidate());
        Files.createSymbolicLink(
                linked.resolve(RECEIPT),
                Files.writeString(
                        container.resolve("file"), "1\nbingo\n" + linked.getFileName() + "\n"));
        retirement.clean(Logger.getAnonymousLogger());
        for (var path :
                List.of(
                        existing,
                        unrelated,
                        damaged,
                        fake,
                        link,
                        copied,
                        linked,
                        world.resolve(RECEIPT))) {
            assertTrue(Files.exists(path), path.toString());
        }
    }

    @Test
    void neverReplacesForeignRequestsOrRetiredLevels() throws Exception {
        Path world = Files.createDirectory(container.resolve("bingo"));
        var retirement = new WorkerWorldRetirement(world);
        var marker = Files.writeString(container.resolve(MARKER), "foreign");
        assertThrows(IOException.class, retirement::prepare);
        assertEquals("foreign", Files.readString(marker));
        assertFalse(Files.exists(world.resolve(RECEIPT)));
        Files.delete(marker);
        var target = retirement.prepare();
        Files.delete(marker);
        Files.createDirectory(target);
        assertThrows(IOException.class, retirement::prepare);
        assertFalse(Files.exists(marker));
        assertTrue(Files.isDirectory(target));
    }

    @Test
    void rejectsControlCharactersMissingWorldAndSymbolicRoots() throws Exception {
        Path target = Files.createDirectory(container.resolve("bingo"));
        Path link = Files.createSymbolicLink(container.resolve("sym"), target);
        Path malformed = Files.createDirectory(container.resolve("line\nbreak"));
        for (var root : List.of(link, malformed, container.resolve("missing"))) {
            assertThrows(IllegalArgumentException.class, () -> new WorkerWorldRetirement(root));
        }
        var retirement = new WorkerWorldRetirement(target);
        Files.delete(target);
        Files.createSymbolicLink(target, malformed);
        assertThrows(IOException.class, retirement::prepare);
        assertFalse(Files.exists(malformed.resolve(RECEIPT)));
    }

    private Path candidate() {
        return container.resolve("bingo.cc-reset-" + UUID.randomUUID());
    }
}
