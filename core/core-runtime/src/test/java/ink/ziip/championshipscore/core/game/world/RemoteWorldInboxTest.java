package ink.ziip.championshipscore.core.game.world;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.model.MatchMessages;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

class RemoteWorldInboxTest {
    private final UUID match = UUID.randomUUID();
    private final RemoteWorldInbox inbox = new RemoteWorldInbox();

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
    void anIdDoesNotIdentifyConflictingAttributesWhileAnOperationIsPending() {
        var original = event(1);
        var sent = inbox.receive(original, ignored -> {}).toCompletableFuture();
        var different =
                MatchMessages.event(
                        match,
                        1,
                        1,
                        MatchEventType.HEARTBEAT,
                        Map.of("onlinePlayers", "1"),
                        Clock.systemUTC());
        assertEquals(original.messageId(), different.messageId());
        var result = inbox.receive(different, ignored -> fail("side effect")).toCompletableFuture();
        assertTrue(result.isDone());
        assertFalse(result.join());
        assertFalse(sent.isDone());
        inbox.reject(inbox.applying(), null);
        assertFalse(sent.join());
    }

    @Test
    void scheduledRetryCannotWriteAfterTheMatchIsClosed() throws Exception {
        var writes = new AtomicInteger();
        var active = new AtomicBoolean(true);
        var response =
                inbox.receive(
                                event(1),
                                delivery ->
                                        inbox.persist(
                                                delivery,
                                                () -> {
                                                    if (writes.incrementAndGet() == 1)
                                                        return CompletableFuture.failedFuture(
                                                                new SQLException("reply lost"));
                                                    return CompletableFuture.completedFuture(null);
                                                },
                                                () -> active.getAndSet(false)))
                        .toCompletableFuture();
        var settled = response.handle((success, failure) -> failure);
        assertNotNull(settled.get(3, TimeUnit.SECONDS));
        assertEquals(1, writes.get());
        assertTrue(inbox.failedCommit());
    }

    @Test
    void permanentConflictDoesNotBlockTheSharedStreamOrReplayAnAppliedEffect() {
        for (var failure :
                java.util.List.of(
                        new java.sql.SQLNonTransientException("wrong owner"),
                        new IllegalStateException("invalid epoch"))) {
            var queue = new RemoteWorldInbox();
            var first = event(1);
            var count = new AtomicInteger();
            var response =
                    queue.receive(
                                    first,
                                    delivery ->
                                            queue.persist(
                                                    delivery,
                                                    () -> {
                                                        count.incrementAndGet();
                                                        return CompletableFuture.failedFuture(
                                                                new java.util.concurrent
                                                                        .CompletionException(
                                                                        failure));
                                                    },
                                                    () -> true))
                            .toCompletableFuture();
            assertTrue(response.isCompletedExceptionally());
            var duplicate =
                    queue.receive(first, ignored -> fail("effect replayed")).toCompletableFuture();
            assertTrue(duplicate.isCompletedExceptionally());
            assertFalse(
                    queue.receive(event(2), ignored -> fail("sequence gap"))
                            .toCompletableFuture()
                            .join());
            assertEquals(1, count.get());
        }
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

    @Test
    void permanentObservationFailureAllowsOnlyMatchingTerminalRecovery() {
        var failed =
                inbox.receive(
                        event(1),
                        delivery ->
                                inbox.persist(
                                        delivery,
                                        () ->
                                                CompletableFuture.failedFuture(
                                                        new IllegalStateException("failed")),
                                        () -> true));
        assertTrue(failed.toCompletableFuture().isCompletedExceptionally());
        for (var type : java.util.List.of(MatchEventType.ABORTED, MatchEventType.RELEASED)) {
            var terminal =
                    MatchMessages.event(
                            match,
                            1,
                            type == MatchEventType.ABORTED ? 3 : 4,
                            type,
                            type == MatchEventType.RELEASED
                                    ? Map.of("worlds", "reset")
                                    : Map.of("reason", "failed"),
                            Clock.systemUTC());
            var reconciled = new AtomicBoolean(false);
            assertTrue(
                    RemoteWorldInbox.dispatch(
                                    terminal,
                                    () -> {
                                        reconciled.set(true);
                                        return CompletableFuture.<Void>completedFuture(null);
                                    },
                                    () -> {
                                        assertFalse(inbox.failedCommit());
                                        return inbox.receive(
                                                terminal,
                                                delivery ->
                                                        inbox.persist(
                                                                delivery,
                                                                () ->
                                                                        CompletableFuture
                                                                                .completedFuture(
                                                                                        null),
                                                                () -> true));
                                    })
                            .toCompletableFuture()
                            .join());
            assertEquals(type == MatchEventType.ABORTED, reconciled.get());
        }
        assertFalse(inbox.failedCommit());
    }
}
