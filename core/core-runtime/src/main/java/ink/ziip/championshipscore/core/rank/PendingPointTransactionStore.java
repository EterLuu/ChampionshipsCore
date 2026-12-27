package ink.ziip.championshipscore.core.rank;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.rank.entry.GameStatusEntry;
import ink.ziip.championshipscore.core.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.CRC32C;

/** Single-writer journal. A score can reach SQL only after its entire frame is forced to disk. */
final class PendingPointTransactionStore {
    private static final byte[] MAGIC = "CCWAL001".getBytes(StandardCharsets.US_ASCII);
    private static final byte STAGE_BATCH = 1;
    private static final byte ACK_BATCH = 2;
    private static final byte RENAME_AREA = 3;
    private static final int FRAME_HEADER_BYTES = Integer.BYTES * 2 + Byte.BYTES;
    private static final int MAX_FRAME_BYTES = 16 * 1024 * 1024;
    private static final int COMPACT_AFTER_ACKS = 64;

    private final Logger logger;
    private final Path file;
    private final Path legacyFile;
    private final Map<UUID, PlayerPointEntry> pending = new LinkedHashMap<>();
    private final Map<UUID, PlayerPointEntry> unstaged = new LinkedHashMap<>();
    private boolean loaded;
    private boolean interruptedAppend;
    private long durableLength;
    private int acknowledgements;

    PendingPointTransactionStore(@NotNull RuntimePlugin plugin) {
        this(plugin.paths().pointWalFile(), plugin.getLogger());
    }

    PendingPointTransactionStore(Path path, Logger logger) {
        String name = path.getFileName().toString();
        this.file =
                name.endsWith(".yml")
                        ? path.resolveSibling(name.substring(0, name.length() - 4) + ".wal")
                        : path;
        this.legacyFile =
                name.endsWith(".wal")
                        ? path.resolveSibling(name.substring(0, name.length() - 4) + ".yml")
                        : path;
        this.logger = logger;
    }

    synchronized List<PlayerPointEntry> load() {
        loaded = false;
        interruptedAppend = false;
        pending.clear();
        unstaged.clear();
        durableLength = 0;
        acknowledgements = 0;
        try {
            if (Files.exists(file)) replay();
            if (!file.equals(legacyFile) && Files.isRegularFile(legacyFile)) {
                importLegacy();
                // The WAL wins on duplicate ids if shutdown interrupted a previous import.
                appendStage(unstaged.values());
                unstaged.clear();
                Files.move(
                        legacyFile,
                        legacyFile.resolveSibling(legacyFile.getFileName() + ".migrated"),
                        StandardCopyOption.REPLACE_EXISTING);
                forceDirectory();
            }
            loaded = true;
            return List.copyOf(pending.values());
        } catch (IOException
                | IllegalArgumentException
                | org.bukkit.configuration.InvalidConfigurationException failure) {
            throw new IllegalStateException("Cannot read the score journal", failure);
        }
    }

    private void importLegacy()
            throws IOException, org.bukkit.configuration.InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(legacyFile.toFile());
        ConfigurationSection root = yaml.getConfigurationSection("transactions");
        if (root == null) {
            if (!yaml.getKeys(false).isEmpty())
                throw new IllegalStateException("Invalid score journal root");
            return;
        }

        for (String key : root.getKeys(false)) {
            try {
                UUID transactionId = UUID.fromString(key);
                String path = "transactions." + key + ".";
                String storedGame = yaml.getString(path + "game", "");
                var game = GameTypeEnum.fromStored(storedGame);
                boolean legacy =
                        !yaml.contains(path + "run-id") && !yaml.contains(path + "test-run");
                if (!legacy && !yaml.isBoolean(path + "test-run"))
                    throw new IllegalArgumentException("Missing test-run flag");
                UUID runId =
                        legacy
                                ? GameStatusEntry.legacyRunId(storedGame)
                                : UUID.fromString(yaml.getString(path + "run-id", ""));
                PlayerPointEntry entry =
                        PlayerPointEntry.builder()
                                .transactionId(transactionId)
                                .uuid(UUID.fromString(yaml.getString(path + "uuid", "")))
                                .username(yaml.getString(path + "username", ""))
                                .teamId(yaml.getInt(path + "team-id"))
                                .team(yaml.getString(path + "team", ""))
                                .rivalId(yaml.getInt(path + "rival-id"))
                                .rival(yaml.getString(path + "rival", ""))
                                .game(game)
                                .runId(runId)
                                .testRun(
                                        legacy
                                                ? yaml.getInt(path + "team-id") < 0
                                                : yaml.getBoolean(path + "test-run"))
                                .area(yaml.getString(path + "area", ""))
                                .round(yaml.getString(path + "round", ""))
                                .points(yaml.getDouble(path + "points"))
                                .time(yaml.getString(path + "time", ""))
                                .valid(1)
                                .build();
                if (pending.putIfAbsent(transactionId, entry) == null)
                    unstaged.put(transactionId, entry);
            } catch (IllegalArgumentException exception) {
                throw new IllegalStateException("Invalid score transaction: " + key, exception);
            }
        }
    }

    synchronized boolean stage(@NotNull PlayerPointEntry entry) {
        return stageAll(List.of(entry));
    }

    synchronized boolean stageAll(@NotNull List<PlayerPointEntry> entries) {
        if (entries.stream()
                .anyMatch(entry -> entry.getTransactionId() == null || entry.getRunId() == null))
            throw new IllegalArgumentException("Score transaction and run ids are required");
        if (!loaded) load();
        for (var entry : entries) {
            // Never change frozen ownership or amounts when retrying the same transaction.
            var id = entry.getTransactionId();
            if (pending.putIfAbsent(id, entry) == null) unstaged.put(id, entry);
        }
        return ensureDurable();
    }

    /** A rejected settlement must never become eligible for SQL on a later retry. */
    synchronized boolean stageSettlement(List<PlayerPointEntry> entries) {
        if (stageAll(entries) || persistStaged()) return true;
        for (var entry : entries) {
            UUID id = entry.getTransactionId();
            if (unstaged.remove(id) != null) pending.remove(id);
        }
        return false;
    }

    private boolean ensureDurable() {
        return unstaged.isEmpty() || persistStaged();
    }

    private boolean persistStaged() {
        long previous = durableLength;
        try {
            appendStage(unstaged.values());
        } catch (IOException failure) {
            report(failure);
            // A close error after a successful force cannot invalidate that durable frame.
            if (durableLength == previous) return false;
        }
        unstaged.clear();
        return true;
    }

    synchronized boolean hasPending() {
        return !pending.isEmpty();
    }

    synchronized List<PlayerPointEntry> snapshotForRetry() {
        return ensureDurable() ? List.copyOf(pending.values()) : List.of();
    }

    synchronized List<PlayerPointEntry> verifiedSnapshot() {
        if (!ensureDurable()) throw new IllegalStateException("Cannot verify the score journal");
        return List.copyOf(pending.values());
    }

    synchronized List<PlayerPointEntry> pendingForUndo(GameStatusEntry target) {
        return verifiedSnapshot().stream()
                .filter(
                        entry ->
                                !entry.isTestRun()
                                        && entry.getGame() == target.getGame()
                                        && target.getRunId().equals(entry.getRunId()))
                .toList();
    }

    synchronized void complete(@NotNull UUID transactionId) {
        completeAll(List.of(transactionId));
    }

    synchronized void completeAll(@NotNull Collection<UUID> transactionIds) {
        if (!loaded) load();
        if (!ensureDurable()) return;
        try {
            append(
                    ACK_BATCH,
                    out -> {
                        out.writeInt(transactionIds.size());
                        for (UUID id : transactionIds) writeUuid(out, id);
                    });
            transactionIds.forEach(pending::remove);
            if (++acknowledgements >= COMPACT_AFTER_ACKS || pending.isEmpty())
                compact(pending.values());
        } catch (IOException failure) {
            // A failed ACK remains retryable. A failed compaction leaves the forced ACK intact.
            report(failure);
        }
    }

    // The rank executor serializes this operation and its compensation with staging and ACKs.
    synchronized Runnable renameWithRollback(GameTypeEnum game, String oldArea, String newArea) {
        if (!loaded) load();
        var originals = new LinkedHashMap<UUID, PlayerPointEntry>();
        for (var entry : verifiedSnapshot()) {
            if (entry.getGame() == game && entry.getArea().equalsIgnoreCase(oldArea))
                originals.put(entry.getTransactionId(), entry);
        }
        if (originals.isEmpty()) return () -> {};
        if (!renameArea(game, oldArea, newArea)) return null;
        return () -> restoreAreas(originals);
    }

    private synchronized void restoreAreas(Map<UUID, PlayerPointEntry> originals) {
        // A reverse name-based rename would also move unrelated historical destination rows.
        var restored = new LinkedHashMap<>(pending);
        originals.forEach((id, entry) -> restored.replace(id, entry));
        try {
            compact(restored.values());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        pending.putAll(restored);
    }

    synchronized boolean renameArea(
            @NotNull GameTypeEnum game, @NotNull String oldArea, @NotNull String newArea) {
        if (!loaded) load();
        if (!ensureDurable()) return false;
        try {
            append(
                    RENAME_AREA,
                    out -> {
                        out.writeUTF(game.name());
                        out.writeUTF(oldArea);
                        out.writeUTF(newArea);
                    });
            applyRename(game, oldArea, newArea);
            return true;
        } catch (IOException failure) {
            report(failure);
            return false;
        }
    }

    private void applyRename(GameTypeEnum game, String oldArea, String newArea) {
        pending.replaceAll(
                (id, entry) -> {
                    if (entry.getGame() != game || !entry.getArea().equalsIgnoreCase(oldArea))
                        return entry;
                    return PlayerPointEntry.builder()
                            .id(entry.getId())
                            .transactionId(entry.getTransactionId())
                            .runId(entry.getRunId())
                            .testRun(entry.isTestRun())
                            .uuid(entry.getUuid())
                            .username(entry.getUsername())
                            .teamId(entry.getTeamId())
                            .team(entry.getTeam())
                            .rivalId(entry.getRivalId())
                            .rival(entry.getRival())
                            .game(entry.getGame())
                            .area(newArea)
                            .round(entry.getRound())
                            .points(entry.getPoints())
                            .time(entry.getTime())
                            .valid(entry.getValid())
                            .build();
                });
    }

    private void replay() throws IOException {
        try (var channel =
                FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            var magic = ByteBuffer.allocate(MAGIC.length);
            if (!readFully(channel, magic) || !magic.equals(ByteBuffer.wrap(MAGIC)))
                throw new IOException("Invalid score WAL header");
            durableLength = MAGIC.length;
            var header = ByteBuffer.allocate(FRAME_HEADER_BYTES);
            while (channel.position() < channel.size()) {
                if (!readFully(channel, header.clear())) break;
                int length = header.getInt();
                int checksum = header.getInt();
                byte operation = header.get();
                if (length < 0 || length > MAX_FRAME_BYTES)
                    throw new IOException("Invalid score WAL frame size at " + durableLength);
                if (channel.size() - channel.position() < length) break;
                var payload = ByteBuffer.allocate(length);
                if (!readFully(channel, payload)) break;
                if (checksum != checksum(operation, payload.array()))
                    throw new IOException("Score WAL checksum mismatch at " + durableLength);
                applyFrame(operation, payload.array());
                durableLength = channel.position();
            }
            if (channel.size() != durableLength) {
                logger.warning("Truncating incomplete score WAL tail at byte " + durableLength);
                channel.truncate(durableLength);
                channel.force(true);
            }
        }
    }

    private static boolean readFully(FileChannel channel, ByteBuffer buffer) throws IOException {
        while (buffer.hasRemaining()) if (channel.read(buffer) < 0) return false;
        buffer.flip();
        return true;
    }

    private void applyFrame(byte operation, byte[] bytes) throws IOException {
        var in = new DataInputStream(new ByteArrayInputStream(bytes));
        switch (operation) {
            case STAGE_BATCH -> {
                for (int i = readCount(in); i > 0; i--) {
                    var entry = readEntry(in);
                    pending.putIfAbsent(entry.getTransactionId(), entry);
                }
            }
            case ACK_BATCH -> {
                for (int i = readCount(in); i > 0; i--) pending.remove(readUuid(in));
                acknowledgements++;
            }
            case RENAME_AREA ->
                    applyRename(GameTypeEnum.fromStored(in.readUTF()), in.readUTF(), in.readUTF());
            default -> throw new IOException("Unknown score WAL operation: " + operation);
        }
        if (in.available() != 0) throw new IOException("Trailing data in score WAL frame");
    }

    private static int readCount(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0) throw new IOException("Invalid score WAL batch count");
        return count;
    }

    @FunctionalInterface
    private interface Payload {
        void write(DataOutputStream out) throws IOException;
    }

    private static int checksum(byte operation, byte[] payload) {
        CRC32C crc = new CRC32C();
        crc.update(operation);
        crc.update(payload);
        return (int) crc.getValue();
    }

    private static ByteBuffer frame(byte operation, Payload writer) throws IOException {
        var bytes = new ByteArrayOutputStream();
        writer.write(new DataOutputStream(bytes));
        if (bytes.size() > MAX_FRAME_BYTES) throw new IOException("Score WAL batch too large");
        var payload = bytes.toByteArray();
        return ByteBuffer.allocate(FRAME_HEADER_BYTES + payload.length)
                .putInt(payload.length)
                .putInt(checksum(operation, payload))
                .put(operation)
                .put(payload)
                .flip();
    }

    private static void writeFully(FileChannel channel, ByteBuffer buffer) throws IOException {
        while (buffer.hasRemaining()) channel.write(buffer);
    }

    private void appendStage(Collection<PlayerPointEntry> entries) throws IOException {
        append(STAGE_BATCH, out -> writeEntries(out, entries));
    }

    private void append(byte operation, Payload payload) throws IOException {
        var frame = frame(operation, payload);
        Files.createDirectories(file.toAbsolutePath().getParent());
        try (var channel =
                FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            long length = channel.size();
            if (length < durableLength || (length > durableLength && !interruptedAppend))
                throw new IOException("Score WAL changed unexpectedly");
            // Discard a partial append only if this writer failed before confirming its force.
            if (interruptedAppend) channel.truncate(durableLength);
            channel.position(durableLength);
            interruptedAppend = true;
            try {
                if (durableLength == 0) writeFully(channel, ByteBuffer.wrap(MAGIC));
                writeFully(channel, frame);
                channel.force(true);
                if (durableLength == 0) forceDirectory();
                durableLength = channel.position();
                interruptedAppend = false;
            } catch (IOException failure) {
                // Even a complete frame may have failed its force. Do not leave it replayable.
                try {
                    channel.truncate(durableLength);
                    channel.force(true);
                    if (durableLength == 0) Files.deleteIfExists(file);
                } catch (IOException rollback) {
                    failure.addSuppressed(rollback);
                }
                throw failure;
            }
        }
    }

    private void compact(Collection<PlayerPointEntry> entries) throws IOException {
        Path temporary =
                Files.createTempFile(file.toAbsolutePath().getParent(), "score-", ".wal.tmp");
        try {
            long length;
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                writeFully(channel, ByteBuffer.wrap(MAGIC));
                if (!entries.isEmpty())
                    writeFully(channel, frame(STAGE_BATCH, out -> writeEntries(out, entries)));
                channel.force(true);
                length = channel.position();
            }
            Files.move(
                    temporary,
                    file,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            durableLength = length;
            acknowledgements = 0;
            forceDirectory();
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    // On POSIX a file force alone does not persist creation or atomic replacement of its name.
    private void forceDirectory() throws IOException {
        if (!file.getFileSystem().supportedFileAttributeViews().contains("posix")) return;
        try (var parent =
                FileChannel.open(file.toAbsolutePath().getParent(), StandardOpenOption.READ)) {
            parent.force(true);
        }
    }

    private static void writeUuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void writeEntries(DataOutputStream out, Collection<PlayerPointEntry> entries)
            throws IOException {
        out.writeInt(entries.size());
        for (var entry : entries) {
            writeUuid(out, entry.getTransactionId());
            writeUuid(out, entry.getRunId());
            writeUuid(out, entry.getUuid());
            out.writeBoolean(entry.isTestRun());
            out.writeInt(entry.getId());
            out.writeUTF(entry.getUsername());
            out.writeInt(entry.getTeamId());
            out.writeUTF(entry.getTeam());
            out.writeInt(entry.getRivalId());
            out.writeUTF(entry.getRival());
            out.writeUTF(entry.getGame().name());
            out.writeUTF(entry.getArea());
            out.writeUTF(entry.getRound());
            out.writeDouble(entry.getPoints());
            out.writeUTF(entry.getTime());
            out.writeInt(entry.getValid());
        }
    }

    private static PlayerPointEntry readEntry(DataInputStream in) throws IOException {
        return PlayerPointEntry.builder()
                .transactionId(readUuid(in))
                .runId(readUuid(in))
                .uuid(readUuid(in))
                .testRun(in.readBoolean())
                .id(in.readInt())
                .username(in.readUTF())
                .teamId(in.readInt())
                .team(in.readUTF())
                .rivalId(in.readInt())
                .rival(in.readUTF())
                .game(GameTypeEnum.fromStored(in.readUTF()))
                .area(in.readUTF())
                .round(in.readUTF())
                .points(in.readDouble())
                .time(in.readUTF())
                .valid(in.readInt())
                .build();
    }

    private void report(IOException failure) {
        logger.log(
                Level.SEVERE,
                LogText.formatModuleLog(
                        "Rank",
                        MessageConfig.logText("logs.server.pending-points.file-tag"),
                        MessageConfig.logText("logs.server.pending-points.write-failed", file)),
                failure);
    }
}
