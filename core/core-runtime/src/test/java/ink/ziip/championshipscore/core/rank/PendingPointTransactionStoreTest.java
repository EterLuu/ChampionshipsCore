package ink.ziip.championshipscore.core.rank;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.rank.entry.GameStatusEntry;
import ink.ziip.championshipscore.core.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;
import java.util.zip.CRC32C;

class PendingPointTransactionStoreTest {
    @TempDir Path directory;
    private final Logger logger = Logger.getLogger("point-store-test");

    private final UUID runId = UUID.randomUUID();

    private GameStatusEntry target(GameTypeEnum game) {
        return GameStatusEntry.builder().game(game).runId(runId).build();
    }

    private PlayerPointEntry entry(UUID transaction, double points) {
        return PlayerPointEntry.builder()
                .transactionId(transaction)
                .runId(runId)
                .uuid(UUID.randomUUID())
                .username("Player")
                .teamId(1)
                .team("Red")
                .rivalId(1)
                .rival("Red")
                .game(GameTypeEnum.RiptideRush)
                .area("raft")
                .round("scc")
                .points(points)
                .time("2026-09-19")
                .build();
    }

    @Test
    void batchSurvivesRestartAndAcknowledgesAllTogether() {
        Path file = directory.resolve("pending.yml");
        var store = new PendingPointTransactionStore(file, logger);
        var a = entry(UUID.randomUUID(), 104);
        var b = entry(UUID.randomUUID(), 70);
        assertTrue(store.stageAll(List.of(a, b)));
        var restarted = new PendingPointTransactionStore(file, logger);
        assertEquals(
                Set.of(a.getTransactionId(), b.getTransactionId()),
                new HashSet<>(
                        restarted.load().stream()
                                .map(PlayerPointEntry::getTransactionId)
                                .toList()));
        restarted.completeAll(List.of(a.getTransactionId(), b.getTransactionId()));
        assertTrue(new PendingPointTransactionStore(file, logger).load().isEmpty());
    }

    @Test
    void failedDiskWriteRetainsFrozenBatchAndRetriesWhenStorageRecovers() throws Exception {
        Path parent = directory.resolve("blocked");
        Files.writeString(parent, "not a directory");
        Path file = parent.resolve("pending.yml");
        var store = new PendingPointTransactionStore(file, logger);
        var original = entry(UUID.randomUUID(), 108);
        assertFalse(store.stageAll(List.of(original)));
        assertTrue(
                store.snapshotForRetry().isEmpty(),
                "Do not send an undurable batch to the database");
        assertThrows(
                IllegalStateException.class,
                () -> store.pendingForUndo(target(GameTypeEnum.RiptideRush)));
        Files.delete(parent);
        assertEquals(List.of(original), store.pendingForUndo(target(GameTypeEnum.RiptideRush)));
        assertTrue(store.pendingForUndo(target(GameTypeEnum.Bingo)).isEmpty());
        assertEquals(List.of(original), store.snapshotForRetry());
        assertTrue(store.stageAll(List.of(entry(original.getTransactionId(), 999))));
        var recovered = new PendingPointTransactionStore(file, logger).load();
        assertEquals(1, recovered.size());
        assertEquals(108, recovered.getFirst().getPoints());
        assertEquals(original.getUuid(), recovered.getFirst().getUuid());
    }

    @Test
    void invalidBatchDoesNotLeavePartiallyUnstagedEntries() {
        var store = new PendingPointTransactionStore(directory.resolve("pending.yml"), logger);
        assertThrows(
                IllegalArgumentException.class,
                () -> store.stageAll(List.of(entry(UUID.randomUUID(), 4), entry(null, 70))));
        assertTrue(store.snapshotForRetry().isEmpty());
    }

    @Test
    void legacyJournalIsRewrittenOnceAndCannotFollowANewRegistration() throws Exception {
        Path file = directory.resolve("pending.yml");
        var original = entry(UUID.randomUUID(), 42);
        Files.writeString(
                file,
                """
                transactions:
                  %s:
                    uuid: %s
                    username: Player
                    team-id: 1
                    team: Red
                    rival-id: 1
                    rival: Red
                    game: RiptideRush
                    area: raft
                    round: scc
                    points: 42.0
                    time: '2026-09-19'
                """
                        .formatted(original.getTransactionId(), original.getUuid()));
        var store = new PendingPointTransactionStore(file, logger);
        var migrated = store.load().getFirst();
        assertEquals(GameStatusEntry.legacyRunId("RiptideRush"), migrated.getRunId());
        assertFalse(Files.exists(file));
        assertTrue(Files.isRegularFile(directory.resolve("pending.yml.migrated")));
        assertTrue(Files.isRegularFile(directory.resolve("pending.wal")));
        assertEquals(42, migrated.getPoints());
        assertTrue(store.pendingForUndo(target(GameTypeEnum.RiptideRush)).isEmpty());
        assertTrue(store.renameArea(GameTypeEnum.RiptideRush, "raft", "other"));
        var restarted = new PendingPointTransactionStore(file, logger).load().getFirst();
        assertEquals(migrated.getRunId(), restarted.getRunId());
        assertEquals(original.getTransactionId(), restarted.getTransactionId());
    }

    @Test
    void legacyJournalKeepsTheRunIdentityOfARenamedGame() throws Exception {
        Path file = directory.resolve("pending.yml");
        Files.writeString(
                file,
                """
                transactions:
                  %s:
                    uuid: %s
                    username: Player
                    team-id: 1
                    team: Red
                    rival-id: 1
                    rival: Red
                    game: FrostbiteFrenzy
                    area: fjord
                    round: scc
                    points: 6.0
                    time: '2026-09-19'
                """
                        .formatted(UUID.randomUUID(), UUID.randomUUID()));
        var migrated = new PendingPointTransactionStore(file, logger).load().getFirst();
        assertEquals(GameTypeEnum.FrostbiteShowdown, migrated.getGame());
        assertEquals(GameStatusEntry.legacyRunId("FrostbiteFrenzy"), migrated.getRunId());
    }

    @Test
    void malformedJournalCannotBeSilentlyDiscarded() throws Exception {
        var file = directory.resolve("pending.yml");
        var invalid = "transactions: [";
        Files.writeString(file, invalid);
        assertThrows(
                IllegalStateException.class,
                () -> new PendingPointTransactionStore(file, logger).load());
        assertEquals(invalid, Files.readString(file));
    }

    @Test
    void failedAcknowledgementPreservesIdempotentRetry() throws Exception {
        Path file = directory.resolve("pending.yml");
        var store = new PendingPointTransactionStore(file, logger);
        var original = entry(UUID.randomUUID(), 104);
        assertTrue(store.stage(original));
        Path wal = directory.resolve("pending.wal");
        Path temporary = Files.move(wal, directory.resolve("temporarily-unavailable"));
        Files.createDirectory(wal);
        store.complete(original.getTransactionId());
        Files.delete(wal);
        Files.move(temporary, wal);
        assertEquals(List.of(original), store.snapshotForRetry());
        store.complete(original.getTransactionId());
        assertTrue(store.snapshotForRetry().isEmpty());
    }

    @Test
    void everyMutationForcesFileAndMetadataIncludingCompaction() throws Exception {
        // Reopening alone also succeeds with data still in the OS page cache.
        Path file = directory.resolve("pending.wal");
        Path recording = directory.resolve("wal.jfr");
        var store = new PendingPointTransactionStore(file, logger);
        var row = entry(UUID.randomUUID(), 11);
        try (var events = new Recording()) {
            events.enable("jdk.FileForce").withoutThreshold();
            events.start();
            assertTrue(store.stage(row));
            assertTrue(store.renameArea(GameTypeEnum.RiptideRush, "raft", "ocean"));
            store.complete(row.getTransactionId());
            events.stop();
            events.dump(recording);
        }
        var forces =
                RecordingFile.readAllEvents(recording).stream()
                        .filter(event -> event.getEventType().getName().equals("jdk.FileForce"))
                        .filter(event -> event.getBoolean("metaData"))
                        .map(event -> event.getString("path"))
                        .filter(Objects::nonNull)
                        .map(Path::of)
                        .filter(path -> directory.equals(path.getParent()))
                        .toList();
        assertEquals(3, Collections.frequency(forces, file));
        assertTrue(forces.stream().anyMatch(path -> path.toString().endsWith(".wal.tmp")));
    }

    @Test
    void forcedBatchIsOneChecksummedFrameAndSubsequentOperationsAppend() throws Exception {
        Path file = directory.resolve("pending.wal");
        var store = new PendingPointTransactionStore(file, logger);
        var a = entry(UUID.randomUUID(), 1);
        var b = entry(UUID.randomUUID(), 2);
        assertTrue(store.stageAll(List.of(a, b)));
        byte[] first = Files.readAllBytes(file);
        var frame = ByteBuffer.wrap(first);
        assertEquals("CCWAL001", new String(first, 0, 8, StandardCharsets.US_ASCII));
        frame.position(8);
        assertEquals(first.length - 17, frame.getInt());
        int checksum = frame.getInt();
        var crc = new CRC32C();
        crc.update(first, 16, first.length - 16);
        assertEquals((int) crc.getValue(), checksum);
        assertEquals(1, frame.get());
        assertEquals(2, frame.getInt());
        assertEquals(2, new PendingPointTransactionStore(file, logger).load().size());
        assertTrue(store.renameArea(GameTypeEnum.RiptideRush, "raft", "ocean"));
        byte[] renamed = Files.readAllBytes(file);
        assertArrayEquals(first, Arrays.copyOf(renamed, first.length));
        assertEquals(3, renamed[first.length + 8]);
        store.complete(a.getTransactionId());
        byte[] ack = Files.readAllBytes(file);
        assertArrayEquals(renamed, Arrays.copyOf(ack, renamed.length));
        assertEquals(2, ack[renamed.length + 8]);
        var recovered = new PendingPointTransactionStore(file, logger).load();
        assertEquals(1, recovered.size());
        assertEquals(b.getTransactionId(), recovered.getFirst().getTransactionId());
        assertEquals("ocean", recovered.getFirst().getArea());
    }

    @Test
    void partialHeaderOrPayloadIsTruncatedAndDoesNotHideSubsequentWrites() throws Exception {
        Path file = directory.resolve("pending.wal");
        var store = new PendingPointTransactionStore(file, logger);
        var a = entry(UUID.randomUUID(), 10);
        var b = entry(UUID.randomUUID(), 20);
        assertTrue(store.stage(a));
        byte[] first = Files.readAllBytes(file);
        assertTrue(store.stage(b));
        byte[] complete = Files.readAllBytes(file);
        for (int length : List.of(first.length + 3, first.length + 8, complete.length - 1)) {
            Files.write(file, Arrays.copyOf(complete, length));
            var restarted = new PendingPointTransactionStore(file, logger);
            var recovered = restarted.load();
            assertEquals(1, recovered.size());
            assertEquals(a.getTransactionId(), recovered.getFirst().getTransactionId());
            assertArrayEquals(first, Files.readAllBytes(file));
            assertTrue(restarted.stage(b));
            assertArrayEquals(complete, Files.readAllBytes(file));
        }
    }

    @Test
    void damagedHeaderOrChecksumStopsRecoveryWithoutDiscardingData() throws Exception {
        Path file = directory.resolve("pending.wal");
        var store = new PendingPointTransactionStore(file, logger);
        assertTrue(store.stage(entry(UUID.randomUUID(), 29)));
        byte[] complete = Files.readAllBytes(file);
        for (int offset : List.of(0, 16, complete.length - 1)) {
            byte[] damaged = complete.clone();
            damaged[offset] ^= 1;
            Files.write(file, damaged);
            assertThrows(
                    IllegalStateException.class,
                    () -> new PendingPointTransactionStore(file, logger).load());
            assertArrayEquals(damaged, Files.readAllBytes(file));
        }
    }

    @Test
    void compactionRetainsOnlyOutstandingRowsAndReturnsToAnEmptyHeader() throws Exception {
        Path file = directory.resolve("pending.wal");
        var store = new PendingPointTransactionStore(file, logger);
        var rows = new ArrayList<PlayerPointEntry>();
        for (int i = 0; i < 65; i++) rows.add(entry(UUID.randomUUID(), i));
        assertTrue(store.stageAll(rows));
        long initial = Files.size(file);
        for (int i = 0; i < 64; i++) store.complete(rows.get(i).getTransactionId());
        assertTrue(Files.size(file) < initial);
        var restarted = new PendingPointTransactionStore(file, logger);
        var remaining = restarted.load();
        assertEquals(1, remaining.size());
        assertEquals(rows.getLast().getTransactionId(), remaining.getFirst().getTransactionId());
        restarted.complete(rows.getLast().getTransactionId());
        assertEquals("CCWAL001", Files.readString(file));
        assertTrue(new PendingPointTransactionStore(file, logger).load().isEmpty());
    }

    @Test
    void siblingYamlIsImportedOnceAndCannotOverrideAlreadyFrozenWalRows() throws Exception {
        Path file = directory.resolve("pending-point-transactions.wal");
        Path legacy = directory.resolve("pending-point-transactions.yml");
        var original = entry(UUID.randomUUID(), 42);
        assertTrue(new PendingPointTransactionStore(file, logger).stage(original));
        var fresh = UUID.randomUUID();
        Files.writeString(
                legacy,
                """
                transactions:
                  %s:
                    uuid: %s
                    game: RiptideRush
                    points: 99
                  %s:
                    uuid: %s
                    run-id: %s
                    test-run: true
                    game: RiptideRush
                    points: 123.5
                """
                        .formatted(
                                original.getTransactionId(),
                                UUID.randomUUID(),
                                fresh,
                                UUID.randomUUID(),
                                runId));
        var restarted = new PendingPointTransactionStore(file, logger);
        var rows = restarted.load();
        assertEquals(2, rows.size());
        assertEquals(42, rows.getFirst().getPoints());
        assertEquals(fresh, rows.getLast().getTransactionId());
        assertEquals(runId, rows.getLast().getRunId());
        assertTrue(rows.getLast().isTestRun());
        assertEquals(123.5, rows.getLast().getPoints());
        assertFalse(Files.exists(legacy));
        assertTrue(Files.exists(directory.resolve("pending-point-transactions.yml.migrated")));
        restarted.complete(fresh);
        assertEquals(1, new PendingPointTransactionStore(file, logger).load().size());
    }

    @Test
    void failedRenameRestoresOnlySourceTransactionsAcrossRestart() {
        var file = directory.resolve("pending.wal");
        var store = new PendingPointTransactionStore(file, logger);
        var existing = entry(UUID.randomUUID(), 30);
        var source = entry(UUID.randomUUID(), 40);
        assertTrue(store.stage(existing));
        var game = GameTypeEnum.RiptideRush;
        assertTrue(store.renameArea(game, "raft", "ocean"));
        assertTrue(store.stage(source));
        var undo = store.renameWithRollback(game, "RAFT", "ocean");
        assertNotNull(undo);
        assertEquals(
                List.of("ocean", "ocean"),
                store.verifiedSnapshot().stream().map(PlayerPointEntry::getArea).toList());
        undo.run();
        var rows = new PendingPointTransactionStore(file, logger).load();
        assertEquals(
                List.of("ocean", "raft"), rows.stream().map(PlayerPointEntry::getArea).toList());
        assertEquals(existing.getTransactionId(), rows.getFirst().getTransactionId());
        assertEquals(source.getTransactionId(), rows.getLast().getTransactionId());
    }
}
