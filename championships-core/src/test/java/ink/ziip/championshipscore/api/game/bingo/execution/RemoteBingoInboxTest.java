package ink.ziip.championshipscore.api.game.bingo.execution;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchMessages;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

class RemoteBingoInboxTest {
    private final UUID match = UUID.randomUUID();
    private final RemoteBingoInbox inbox = new RemoteBingoInbox();

    private MatchEvent event(int sequence) {
        return MatchMessages.event(
                match, 1, sequence, MatchEventType.HEARTBEAT, Map.of(), Clock.systemUTC());
    }

    @Test
    void lostCommitResponseRetriesJustTheWriteAndBlocksTheNextOperationUntilDurable()
            throws Exception {
        var effects = new AtomicInteger();
        var writes = new AtomicInteger();
        var retry = new CompletableFuture<Void>();
        var first = event(1);
        var accepted =
                inbox.receive(
                                first,
                                delivery -> {
                                    effects.incrementAndGet();
                                    inbox.persist(
                                            delivery,
                                            () ->
                                                    writes.incrementAndGet() == 1
                                                            ? CompletableFuture.failedFuture(
                                                                    new SQLException("reply lost"))
                                                            : retry,
                                            () -> true);
                                })
                        .toCompletableFuture();
        var duplicate =
                inbox.receive(first, ignored -> fail("duplicate side effect"))
                        .toCompletableFuture();
        assertFalse(
                inbox.receive(event(2), ignored -> fail("skipped sequence"))
                        .toCompletableFuture()
                        .join());
        assertNull(inbox.applying());
        assertFalse(accepted.isDone());
        assertFalse(duplicate.isDone());
        retry.complete(null);
        assertTrue(accepted.get(3, TimeUnit.SECONDS));
        assertTrue(duplicate.get(3, TimeUnit.SECONDS));
        assertTrue(inbox.receive(first, ignored -> fail("replayed")).toCompletableFuture().join());
        assertEquals(1, effects.get());
        assertEquals(2, writes.get());
        assertTrue(
                inbox.receive(
                                event(2),
                                d ->
                                        inbox.persist(
                                                d,
                                                () -> CompletableFuture.completedFuture(null),
                                                () -> true))
                        .toCompletableFuture()
                        .join());
    }

    @Test
    void rejectedOperationDoesNotConsumeSequenceAndLateDispatchCannotRejectItsRetry() {
        var first = event(1);
        var failed = inbox.receive(first, ignored -> {}).toCompletableFuture();
        var stale = inbox.applying();
        inbox.reject(stale, null);
        assertFalse(failed.join());
        var pending = inbox.receive(first, ignored -> {}).toCompletableFuture();
        inbox.reject(stale, new IllegalStateException());
        assertFalse(pending.isDone());
        inbox.persist(inbox.applying(), () -> CompletableFuture.completedFuture(null), () -> true);
        assertTrue(pending.join());
    }
}
