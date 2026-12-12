package ink.ziip.championshipscore.api.rank;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.database.rank.RankDao;
import ink.ziip.championshipscore.util.concurrent.LifecycleTasks;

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
    void retainedBatchIsAcknowledgedOnlyAfterTheSameFrozenRowsBecomeDurable() throws Exception {
        Path parent = Files.createFile(directory.resolve("blocked"));
        var store = new PendingPointTransactionStore(parent.resolve("scores.yml"), logger);
        var row = entry(UUID.randomUUID(), 17);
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
            tasks.submit(journal::retry).join();
            assertFalse(ack.isDone(), "the store retained this batch and can still pay it");
            assertTrue(writes.isEmpty());
            assertThrows(CompletionException.class, () -> tasks.submit(journal::flush).join());
            Files.delete(parent);
            tasks.submit(journal::retry).join();
            assertTrue(ack.get(3, TimeUnit.SECONDS));
            tasks.submit(journal::retry).join();
            assertEquals(List.of(row.getTransactionId()), writes);
        }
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
            tasks.submit(journal::retry).join();
            assertFalse(ack.isDone());
            tasks.close();
            assertTrue(ack.isCancelled());
        } finally {
            tasks.close();
        }
    }
}
