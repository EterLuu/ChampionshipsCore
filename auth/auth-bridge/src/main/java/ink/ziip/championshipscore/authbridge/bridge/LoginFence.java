package ink.ziip.championshipscore.authbridge.bridge;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** One approval per connection, including overlapping attempts for the same UUID. */
final class LoginFence {
    private static final long TTL = Duration.ofSeconds(30).toNanos();
    private final Map<UUID, ArrayDeque<Long>> approvals = new HashMap<>();

    synchronized void approve(UUID id, long now) {
        expire(now);
        approvals.computeIfAbsent(id, ignored -> new ArrayDeque<>()).addLast(now);
    }

    synchronized void finish(UUID id) {
        var queue = approvals.get(id);
        if (queue == null) return;
        queue.removeFirst();
        if (queue.isEmpty()) approvals.remove(id);
    }

    synchronized boolean active(long now) {
        expire(now);
        return !approvals.isEmpty();
    }

    private void expire(long now) {
        approvals
                .values()
                .removeIf(
                        queue -> {
                            while (!queue.isEmpty() && now - queue.getFirst() >= TTL)
                                queue.removeFirst();
                            return queue.isEmpty();
                        });
    }
}
