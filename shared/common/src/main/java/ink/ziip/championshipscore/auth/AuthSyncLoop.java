package ink.ziip.championshipscore.auth;

import java.time.Duration;
import java.util.function.Function;

/** One interruptible outbox consumer per plugin. The synchronizer owns failure logging. */
public abstract class AuthSyncLoop implements AutoCloseable {
    public enum Outcome {
        DRAIN,
        CAUGHT_UP,
        PAUSED,
        FAILED
    }

    private final Thread thread;
    private final Function<Duration, Outcome> sync;
    private final Duration poll;
    private final Duration longPoll;
    private volatile boolean stopped;

    protected AuthSyncLoop(
            String name, Function<Duration, Outcome> sync, long pollSeconds, long longPollSeconds) {
        this.sync = sync;
        poll = Duration.ofSeconds(Math.max(1, pollSeconds));
        longPoll = Duration.ofSeconds(Math.clamp(longPollSeconds, 0, 25));
        thread = Thread.ofPlatform().daemon().name(name).unstarted(this::consume);
    }

    public final void start() {
        thread.start();
    }

    private void consume() {
        Duration wait = Duration.ZERO;
        int failures = 0;
        try {
            while (!stopped && !thread.isInterrupted()) {
                long start = System.nanoTime();
                Outcome outcome = sync.apply(wait);
                if (stopped || thread.isInterrupted()) break;
                Duration previous = wait;
                wait = Duration.ZERO;
                if (outcome == Outcome.FAILED) {
                    Thread.sleep(backoff(++failures, poll));
                    continue;
                }
                failures = 0;
                if (outcome == Outcome.DRAIN) continue;
                if (outcome == Outcome.PAUSED || longPoll.isZero()) {
                    Thread.sleep(poll);
                } else {
                    // Bound empty-response traffic from older servers that ignore waitMs.
                    if (!previous.isZero())
                        Thread.sleep(Duration.ofMillis(50).minusNanos(System.nanoTime() - start));
                    wait = longPoll;
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    static Duration backoff(int failures, Duration poll) {
        return switch (failures) {
            case 1 -> Duration.ofSeconds(1);
            case 2 -> Duration.ofSeconds(2);
            case 3 -> Duration.ofSeconds(5);
            default -> poll;
        };
    }

    @Override
    public final void close() {
        stopped = true;
        thread.interrupt();
        if (Thread.currentThread() == thread) return;
        boolean interrupted = false;
        while (thread.isAlive()) {
            try {
                thread.join();
            } catch (InterruptedException ex) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
