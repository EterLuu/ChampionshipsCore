package ink.ziip.championshipscore.worker.storage;

import ink.ziip.championshipscore.protocol.GameType;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;

/** Idempotent even after an interrupted move. Never overwrite a conflicting durable proof. */
public final class WorkerStorageMigration {
    private WorkerStorageMigration() {}

    public static Path directory(Path folder, String slot) {
        return folder.resolve("slots").resolve(GameType.fromSlot(slot).slotId());
    }

    public static void migrate(Path folder) throws IOException {
        rejectLink(folder);
        rejectLink(folder.resolve("slots"));
        for (var game : GameType.values()) {
            Path old = game == GameType.BINGO ? folder : folder.resolve(game.slotId());
            Path target = directory(folder, game.slotId());
            rejectLink(old);
            rejectLink(target);
            for (var name : List.of("matches", "outbox", "test-releases"))
                move(old.resolve(name), target.resolve(name));
            if (!old.equals(folder) && Files.isDirectory(old)) {
                try (var files = Files.list(old)) {
                    if (files.findAny().isPresent()) continue;
                }
                Files.delete(old);
            }
        }
    }

    private static void rejectLink(Path path) throws IOException {
        if (Files.isSymbolicLink(path)) throw new IOException("Linked worker state: " + path);
    }

    private static void move(Path from, Path to) throws IOException {
        rejectLink(from);
        rejectLink(to);
        if (Files.notExists(from)) return;
        if (Files.isDirectory(from)) {
            Files.createDirectories(to);
            try (var paths = Files.list(from)) {
                for (var child : paths.toList()) move(child, to.resolve(child.getFileName()));
            }
            Files.delete(from);
        } else if (!Files.isRegularFile(from))
            throw new IOException("Unexpected worker state: " + from);
        else if (Files.notExists(to)) Files.move(from, to);
        else if (Files.isRegularFile(to) && Files.mismatch(from, to) == -1) Files.delete(from);
        else throw new IOException("Conflicting worker state: " + to);
    }
}
