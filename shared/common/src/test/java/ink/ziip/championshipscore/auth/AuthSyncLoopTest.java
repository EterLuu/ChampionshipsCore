package ink.ziip.championshipscore.auth;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.auth.AuthSyncLoop.Outcome;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

class AuthSyncLoopTest {
    @Test
    void signingDoesNotRequireAKeyId() throws Exception {
        for (String id : new String[] {null, "", "  ", "explicit"}) {
            var request =
                    new SignedRequests(id, "s".repeat(32))
                            .get(URI.create("https://example.test/changes"), Duration.ofSeconds(1));
            assertEquals(
                    "explicit".equals(id) ? id : null,
                    request.headers().firstValue("X-CC-Key-Id").orElse(null));
            assertTrue(
                    request.headers()
                            .firstValue("X-CC-Signature")
                            .orElseThrow()
                            .matches("[0-9a-f]{64}"));
        }
    }

    @Test
    void perRequestTimeoutIncludesOnlyClampedLongPollAndGrace() throws Exception {
        SignedRequests requests = new SignedRequests("id", "s".repeat(32));
        URI uri = URI.create("http://localhost/changes?after=1&limit=100");
        Duration timeout = Duration.ofSeconds(4);
        var request = requests.changesGet(uri, timeout, Duration.ofSeconds(80));
        assertEquals(uri + "&waitMs=25000", request.uri().toString());
        assertEquals(Duration.ofSeconds(31), request.timeout().orElseThrow());
        assertEquals(
                timeout, requests.changesGet(uri, timeout, Duration.ZERO).timeout().orElseThrow());
        assertEquals(uri, requests.changesGet(uri, timeout, Duration.ofMillis(-1)).uri());
    }

    @Test
    void drainsBeforeLongPollingAndInterruptsFallbackSleep() throws Exception {
        for (long seconds : new long[] {-1, 0, 20, 99}) {
            var waits = new LinkedBlockingQueue<Duration>();
            AtomicInteger calls = new AtomicInteger();
            try (var loop =
                    new AuthSyncLoop(
                            "test-sync",
                            wait -> {
                                waits.add(wait);
                                return switch (calls.incrementAndGet()) {
                                    case 1 -> Outcome.DRAIN;
                                    case 2 -> Outcome.CAUGHT_UP;
                                    default -> Outcome.PAUSED;
                                };
                            },
                            60,
                            seconds) {}) {
                loop.start();
                assertEquals(Duration.ZERO, waits.poll(2, TimeUnit.SECONDS));
                assertEquals(Duration.ZERO, waits.poll(2, TimeUnit.SECONDS));
                if (seconds > 0)
                    assertEquals(
                            Duration.ofSeconds(Math.min(seconds, 25)),
                            waits.poll(2, TimeUnit.SECONDS));
                else assertNull(waits.poll(50, TimeUnit.MILLISECONDS));
            }
        }
    }

    @Test
    void backoffReachesConfiguredPollInterval() {
        int attempt = 1;
        for (int seconds : new int[] {1, 2, 5, 12, 12})
            assertEquals(
                    Duration.ofSeconds(seconds),
                    AuthSyncLoop.backoff(attempt++, Duration.ofSeconds(12)));
    }
}
