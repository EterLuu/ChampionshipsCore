package ink.ziip.championshipscore.core.rank;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.database.rank.RankDao;
import ink.ziip.championshipscore.core.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.core.util.concurrent.LifecycleTasks;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.logging.Logger;

class ScoreJournalTest {
    @TempDir Path directory;
    private final UUID runId = UUID.randomUUID();
    private final Logger logger = Logger.getAnonymousLogger();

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
    void delayedSqlCannotHoldTheArenaAndIncompleteFlushCannotPublish() throws Exception {
        var store = new PendingPointTransactionStore(directory.resolve("scores.yml"), logger);
        var row = entry(UUID.randomUUID(), 42);
        var sql = new CountDownLatch(1);
        var connected = new AtomicBoolean();
        var commits = new AtomicInteger();
        var attempts = new CopyOnWriteArrayList<UUID>();
        var dao =
                proxy(
                        RankDao.class,
                        (p, m, a) -> {
                            assertEquals("addPlayerPoints", m.getName());
                            var written = (PlayerPointEntry) ((List<?>) a[0]).getFirst();
                            attempts.add(written.getTransactionId());
                            assertTrue(sql.await(5, TimeUnit.SECONDS));
                            return connected.get();
                        });
        try (var tasks = new LifecycleTasks("score-test", 16)) {
            tasks.start();
            var journal = new ScoreJournal(store, dao, tasks, commits::incrementAndGet, logger);
            try {
                assertTrue(
                        journal.append(List.of(row))
                                .toCompletableFuture()
                                .get(3, TimeUnit.SECONDS));
                assertEquals(
                        1,
                        new PendingPointTransactionStore(directory.resolve("scores.yml"), logger)
                                .load()
                                .size());
            } finally {
                sql.countDown();
            }
            assertThrows(CompletionException.class, () -> tasks.submit(journal::flush).join());
            assertEquals(0, commits.get());
            connected.set(true);
            tasks.submit(journal::flush).join();
            tasks.submit(journal::retry).join();
            assertEquals(Collections.nCopies(3, row.getTransactionId()), attempts);
            assertEquals(1, commits.get());
            assertTrue(store.verifiedSnapshot().isEmpty());
        }
    }

    @Test
    void oneImmediateRetryCanRecoverBeforeReleasingTheArena() throws Exception {
        Path parent = Files.createFile(directory.resolve("transient"));
        var store = new PendingPointTransactionStore(parent.resolve("scores.yml"), logger);
        var failures = new AtomicInteger();
        logger.setFilter(
                record -> {
                    if (record.getThrown() instanceof java.io.IOException) {
                        failures.incrementAndGet();
                        try {
                            Files.delete(parent);
                        } catch (java.io.IOException failure) {
                            throw new AssertionError(failure);
                        }
                    }
                    return false;
                });
        var row = entry(UUID.randomUUID(), 17);
        var dao = proxy(RankDao.class, (p, m, a) -> false);
        try (var tasks = new LifecycleTasks("retry-test", 8)) {
            tasks.start();
            var journal =
                    new ScoreJournal(store, dao, tasks, () -> fail("SQL not committed"), logger);
            assertTrue(journal.append(List.of(row)).toCompletableFuture().get(3, TimeUnit.SECONDS));
            assertEquals(1, failures.get());
            assertEquals(
                    row.getTransactionId(),
                    new PendingPointTransactionStore(parent.resolve("scores.yml"), logger)
                            .load()
                            .getFirst()
                            .getTransactionId());
        }
    }

    @Test
    void persistentDiskFailureRejectsTheBatchAndRecoveryNeverCommitsIt() throws Exception {
        Path parent = Files.createFile(directory.resolve("blocked"));
        var store = new PendingPointTransactionStore(parent.resolve("scores.yml"), logger);
        var row = entry(UUID.randomUUID(), 17);
        var failures = new AtomicInteger();
        logger.setFilter(
                record -> {
                    if (record.getThrown() instanceof java.io.IOException)
                        failures.incrementAndGet();
                    return false;
                });
        var writes = new CopyOnWriteArrayList<UUID>();
        var dao =
                proxy(
                        RankDao.class,
                        (p, m, a) -> {
                            assertEquals("addPlayerPoints", m.getName());
                            for (var value : (List<?>) a[0])
                                writes.add(((PlayerPointEntry) value).getTransactionId());
                            return true;
                        });
        try (var tasks = new LifecycleTasks("disk-test", 8)) {
            tasks.start();
            var journal = new ScoreJournal(store, dao, tasks, () -> {}, logger);
            var ack = journal.append(List.of(row)).toCompletableFuture();
            assertFalse(ack.get(3, TimeUnit.SECONDS));
            assertEquals(2, failures.get());
            tasks.submit(journal::retry).join();
            assertTrue(writes.isEmpty());
            assertFalse(journal.hasPending());
            Files.delete(parent);
            tasks.submit(journal::retry).join();
            assertFalse(ack.join(), "recovery must not turn a failed settlement into a success");
            tasks.submit(journal::retry).join();
            tasks.submit(journal::flush).join();
            assertTrue(writes.isEmpty());
            assertTrue(store.load().isEmpty());
        }
    }

    @Test
    void rejectedBatchPreservesAnEarlierDurableTransaction() throws Exception {
        Path wal = directory.resolve("scores.wal");
        var store = new PendingPointTransactionStore(wal, logger);
        var original = entry(UUID.randomUUID(), 8);
        assertTrue(store.stage(original));
        Path saved = Files.move(wal, directory.resolve("saved"));
        Files.createDirectory(wal);
        logger.setFilter(record -> false);
        assertFalse(
                store.stageSettlement(
                        List.of(
                                entry(original.getTransactionId(), 99),
                                entry(UUID.randomUUID(), 5))));
        Files.delete(wal);
        Files.move(saved, wal);
        assertEquals(List.of(original), store.snapshotForRetry());
        assertEquals(8, store.load().getFirst().getPoints());
    }

    @Test
    void anInvalidBatchFailsImmediatelyAndUnloadCancelsOnlyOutstandingWaits() throws Exception {
        Path parent = Files.createFile(directory.resolve("blocked"));
        var store = new PendingPointTransactionStore(parent.resolve("scores.yml"), logger);
        var dao =
                proxy(
                        RankDao.class,
                        (p, m, a) -> {
                            throw new AssertionError(m);
                        });
        var tasks = new LifecycleTasks("disk-test", 8);
        tasks.start();
        var journal = new ScoreJournal(store, dao, tasks, () -> fail("no publish"), logger);
        try {
            assertThrows(
                    CompletionException.class,
                    () -> journal.append(List.of(entry(null, 1))).toCompletableFuture().join());
            var ack = journal.append(List.of(entry(UUID.randomUUID(), 1))).toCompletableFuture();
            assertFalse(ack.get(3, TimeUnit.SECONDS));
            var blocked = new CountDownLatch(1);
            tasks.submit(
                    () -> {
                        try {
                            blocked.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException stopped) {
                            Thread.currentThread().interrupt();
                        }
                    });
            var outstanding =
                    journal.append(List.of(entry(UUID.randomUUID(), 2))).toCompletableFuture();
            tasks.close();
            assertTrue(outstanding.isCancelled());
            assertFalse(ack.join());
        } finally {
            tasks.close();
        }
    }
}
