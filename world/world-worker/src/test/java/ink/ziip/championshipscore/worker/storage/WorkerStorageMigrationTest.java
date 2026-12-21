package ink.ziip.championshipscore.worker.storage;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;

class WorkerStorageMigrationTest {
    @Test
    void migratesProofsAndPendingEventsIndependently(@TempDir Path root) throws Exception {
        for (String prefix : List.of("", "minehunt/"))
            for (String entry :
                    List.of(
                            "matches/settled/a.receipt",
                            "matches/a.claim",
                            "outbox/event",
                            "test-releases/test.release")) {
                var file = root.resolve(prefix + entry);
                Files.createDirectories(file.getParent());
                Files.writeString(file, prefix + entry);
            }
        WorkerStorageMigration.migrate(root);
        WorkerStorageMigration.migrate(root);
        for (String slot : List.of("bingo", "minehunt"))
            for (String entry :
                    List.of(
                            "matches/settled/a.receipt",
                            "matches/a.claim",
                            "outbox/event",
                            "test-releases/test.release"))
                assertEquals(
                        (slot.equals("bingo") ? "" : "minehunt/") + entry,
                        Files.readString(root.resolve("slots/" + slot + "/" + entry)));
        assertTrue(Files.notExists(root.resolve("minehunt")));
        assertTrue(Files.notExists(root.resolve("matches")));
    }

    @Test
    void neverOverwritesConflictingProofs(@TempDir Path root) throws Exception {
        var old = Files.createDirectories(root.resolve("matches")).resolve("claim");
        var current = Files.createDirectories(root.resolve("slots/bingo/matches")).resolve("claim");
        Files.writeString(old, "old");
        Files.writeString(current, "new");
        assertThrows(IOException.class, () -> WorkerStorageMigration.migrate(root));
        assertEquals("old", Files.readString(old));
        assertEquals("new", Files.readString(current));
    }
}
