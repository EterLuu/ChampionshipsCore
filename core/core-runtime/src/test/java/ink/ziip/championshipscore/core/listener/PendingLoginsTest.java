package ink.ziip.championshipscore.core.listener;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.player.entry.PlayerIdentityMigrationResult;
import ink.ziip.championshipscore.core.test.TestIdentityRegistry.BindingSnapshot;

import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.TimeUnit;

class PendingLoginsTest {
    private final UUID id = UUID.randomUUID();
    private final InetSocketAddress first = new InetSocketAddress("127.0.0.1", 27401);
    private final InetSocketAddress second = new InetSocketAddress("127.0.0.1", 27402);
    private final PendingLogins pending = new PendingLogins();
    private final BindingSnapshot lease =
            new BindingSnapshot(
                    UUID.randomUUID(),
                    1,
                    "Alice",
                    id,
                    id,
                    java.time.Instant.now().plusSeconds(120),
                    ink.ziip.championshipscore.core.test.TestIdentityRegistry.BindingState
                            .OBSERVED);
    private final PendingLogins.Formal formal =
            new PendingLogins.Formal(
                    new PlayerIdentityMigrationResult(
                            "Alice", id, Set.of(), null, 0, false, true, null));

    @Test
    void overlappingConnectionsOfTheSameUuidHaveIndependentOneShotDecisions() {
        var test = new PendingLogins.Test(lease);
        pending.accept(id, first, test, 0);
        pending.accept(id, second, formal, 1);
        assertNull(pending.consume(UUID.randomUUID(), second, "Alice", 2));
        assertSame(formal, pending.consume(id, second, "Alice", 3));
        assertNull(pending.consume(id, second, "Alice", 4));
        assertSame(test, pending.consume(id, first, "Alice", 5));
        assertNull(pending.consume(id, first, "Alice", 6));
    }

    @Test
    void invalidOrExpiredAttemptsCannotFallThroughToTheOtherIdentityPath() {
        assertThrows(
                IllegalArgumentException.class,
                () -> pending.accept(UUID.randomUUID(), first, formal, 0));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        pending.accept(
                                id,
                                first,
                                new PendingLogins.Formal(
                                        PlayerIdentityMigrationResult.failed(
                                                "Alice", id, "conflict")),
                                0));
        pending.accept(id, first, formal, 0);
        assertNull(pending.consume(id, first, "Mallory", 1));
        assertNull(pending.consume(id, first, "Alice", 2));
        pending.accept(id, second, new PendingLogins.Test(lease), 3);
        assertNull(pending.consume(id, second, "Alice", TimeUnit.MINUTES.toNanos(3)));
    }
}
