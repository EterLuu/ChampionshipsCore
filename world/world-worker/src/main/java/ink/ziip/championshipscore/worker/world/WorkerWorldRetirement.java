package ink.ziip.championshipscore.worker.world;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The supervisor consumes the outer marker. Only a receipt moved with the level authorizes
 * deletion.
 */
final class WorkerWorldRetirement {
    static final String MARKER = ".championships-bingo-reset";
    static final String RECEIPT = ".championships-bingo-retired";
    private final Path root;
    private final Path container;
    private final String prefix;

    WorkerWorldRetirement(Path worldRoot) {
        root = worldRoot.toAbsolutePath().normalize();
        container = root.getParent();
        if (container == null
                || !Files.isDirectory(root, NOFOLLOW_LINKS)
                || root.getFileName().toString().chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Unsafe Bingo world root: " + worldRoot);
        prefix = root.getFileName() + ".cc-reset-";
    }

    Path prepare() throws IOException {
        if (!Files.isDirectory(root, NOFOLLOW_LINKS))
            throw new IOException("Bingo world root changed before reset");
        Path receipt = root.resolve(RECEIPT);
        Path marker = container.resolve(MARKER);
        if (Files.notExists(receipt, NOFOLLOW_LINKS)) {
            if (!Files.notExists(marker, NOFOLLOW_LINKS))
                throw new IOException("A different reset handoff already exists");
            Path temporary = Files.createTempFile(root, RECEIPT, ".tmp");
            try {
                try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                    var buffer =
                            ByteBuffer.wrap(
                                    contents(prefix + UUID.randomUUID())
                                            .getBytes(StandardCharsets.UTF_8));
                    while (buffer.hasRemaining()) channel.write(buffer);
                    channel.force(true);
                }
                // Publish complete files without clobbering concurrent or unprocessed requests.
                Files.createLink(receipt, temporary);
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
        String name = readReceipt(receipt);
        if (name == null || !Files.notExists(container.resolve(name), NOFOLLOW_LINKS))
            throw new IOException("Invalid or conflicting Bingo world receipt");
        if (Files.notExists(marker, NOFOLLOW_LINKS)) {
            Files.createLink(marker, receipt);
        } else if (!Files.isRegularFile(marker, NOFOLLOW_LINKS)
                || !Files.isSameFile(marker, receipt)) {
            throw new IOException("A different reset handoff already exists");
        }
        return container.resolve(name);
    }

    private String contents(String name) {
        return "1\n" + root.getFileName() + "\n" + name + "\n";
    }

    private String readReceipt(Path receipt) throws IOException {
        if (!Files.isRegularFile(receipt, NOFOLLOW_LINKS)) return null;
        String payload;
        try (var stream = Files.newInputStream(receipt, NOFOLLOW_LINKS)) {
            payload = new String(stream.readNBytes(1024), StandardCharsets.UTF_8);
        }
        String[] fields = payload.split("\n", -1);
        if (fields.length != 4
                || !payload.equals(contents(fields[2]))
                || !fields[2].startsWith(prefix)) return null;
        try {
            UUID id = UUID.fromString(fields[2].substring(prefix.length()));
            return fields[2].equals(prefix + id) ? fields[2] : null;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    void clean(Logger logger) {
        try (var entries =
                Files.newDirectoryStream(
                        container, p -> p.getFileName().toString().startsWith(prefix))) {
            for (Path entry : entries) {
                try {
                    if (!Files.isDirectory(entry, NOFOLLOW_LINKS)) continue;
                    Path receipt = entry.resolve(RECEIPT);
                    if (!entry.getFileName().toString().equals(readReceipt(receipt))) {
                        logger.warning("Skipping unverified Bingo world " + entry.getFileName());
                        continue;
                    }
                    deleteRetired(entry, receipt);
                    logger.info("Deleted retired Bingo world " + entry.getFileName());
                } catch (IOException failure) {
                    logger.log(
                            Level.WARNING,
                            "Unable to delete retired Bingo world " + entry.getFileName(),
                            failure);
                }
            }
        } catch (IOException failure) {
            logger.log(Level.WARNING, "Unable to scan retired Bingo worlds", failure);
        }
    }

    private static void deleteRetired(Path root, Path receipt) throws IOException {
        Files.walkFileTree(
                root,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes)
                            throws IOException {
                        if (!file.equals(receipt)) Files.delete(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path directory, IOException failure)
                            throws IOException {
                        if (failure != null) throw failure;
                        // Keep the receipt through partial failures so the next startup can retry
                        // safely.
                        if (directory.equals(root)) Files.delete(receipt);
                        Files.delete(directory);
                        return FileVisitResult.CONTINUE;
                    }
                });
    }
}
