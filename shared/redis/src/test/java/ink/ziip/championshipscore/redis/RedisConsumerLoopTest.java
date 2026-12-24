package ink.ziip.championshipscore.redis;

import static org.junit.jupiter.api.Assertions.*;

import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisConnectionException;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CompletionException;
import java.util.logging.*;

class RedisConsumerLoopTest {
    @Test
    void blockingReadsIncludeCommandBudget() {
        assertEquals(
                Duration.ofSeconds(10),
                RedisConsumerLoop.readTimeout(Duration.ofSeconds(2), Duration.ofSeconds(5)));
        assertEquals(
                Duration.ofSeconds(18),
                RedisConsumerLoop.readTimeout(Duration.ofSeconds(13), Duration.ofSeconds(5)));
    }

    @Test
    void retriesAreJitteredAndCapped() {
        var sampled = new java.util.HashSet<Long>();
        for (int n = 0; n < 100; n++) {
            long delay = RedisConsumerLoop.retryDelay(n);
            long cap = Math.min(5000, 100L << Math.min(6, n));
            assertTrue(delay >= cap / 2 && delay <= cap);
            if (n >= 6) sampled.add(delay);
        }
        assertTrue(sampled.size() > 1);
    }

    @Test
    void throttlesTransientFailuresAndReportsRecoveryOnce() {
        var records = new ArrayList<LogRecord>();
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(
                new Handler() {
                    public void publish(LogRecord r) {
                        records.add(r);
                    }

                    public void flush() {}

                    public void close() {}
                });
        var log = new RedisFailureLog(logger, "test");
        log.accept(new CompletionException(new RedisConnectionException("down")));
        for (int i = 0; i < 7; i++) log.accept(new RedisCommandTimeoutException("late"));
        log.recovered();
        log.recovered();
        var bug = new IllegalStateException();
        log.accept(bug);
        assertEquals(
                java.util.List.of(
                        Level.WARNING, Level.WARNING, Level.SEVERE, Level.INFO, Level.SEVERE),
                records.stream().map(LogRecord::getLevel).toList());
        assertNull(records.getFirst().getThrown());
        assertSame(bug, records.getLast().getThrown());
    }

    @Test
    void synchronousTransportRejectionUsesTheSameFailurePath() {
        var failure = new RedisConnectionException("unreachable");
        var rejected =
                RedisConsumerLoop.submit(
                        () -> {
                            throw failure;
                        });
        var wrapped =
                assertThrows(
                        CompletionException.class, () -> rejected.toCompletableFuture().join());
        assertSame(failure, wrapped.getCause());
        assertTrue(RedisFailureLog.transientFailure(wrapped));
    }
}
