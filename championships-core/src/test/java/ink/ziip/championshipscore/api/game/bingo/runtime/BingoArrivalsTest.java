package ink.ziip.championshipscore.api.game.bingo.runtime;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

class BingoArrivalsTest {
    @Test
    void aFailedConnectionCanBeRetriedOrRemovedWithoutWaitingForItsStaleCallback() {
        var arrivals = new BingoArrivals();
        var starts = new AtomicInteger();
        var id = UUID.randomUUID();
        var old = arrivals.placing(List.of(id));
        arrivals.afterScatter(starts::incrementAndGet);
        var retry = arrivals.placing(List.of(id));
        old.run();
        assertTrue(arrivals.pending(id));
        assertEquals(0, starts.get());
        arrivals.depart(id);
        assertFalse(arrivals.pending(id));
        assertEquals(1, starts.get());
        retry.run();
        assertEquals(1, starts.get());
    }

    @Test
    void preparesOnceAfterSuccessfulSetupAndOnlyRestoresOnReconnect() {
        var arrivals = new BingoArrivals();
        var first = new AtomicInteger();
        var restore = new AtomicInteger();
        var player = UUID.randomUUID();
        assertThrows(
                IllegalStateException.class,
                () ->
                        arrivals.prepare(
                                player,
                                () -> {
                                    throw new IllegalStateException();
                                },
                                restore::incrementAndGet));
        arrivals.prepare(player, first::incrementAndGet, restore::incrementAndGet);
        arrivals.prepare(player, first::incrementAndGet, restore::incrementAndGet);
        arrivals.prepare(UUID.randomUUID(), first::incrementAndGet, restore::incrementAndGet);
        assertEquals(2, first.get());
        assertEquals(1, restore.get());
    }

    @Test
    void onlyTheLatestPlacementForEachParticipantCanReleaseTheCountdown() {
        for (boolean reconnectFirst : new boolean[] {true, false}) {
            var arrivals = new BingoArrivals();
            var starts = new AtomicInteger();
            var alice = UUID.randomUUID();
            var group = arrivals.placing(List.of(alice, UUID.randomUUID()));
            arrivals.afterScatter(starts::incrementAndGet);
            var reconnect = arrivals.placing(List.of(alice));
            var late = arrivals.placing(List.of(UUID.randomUUID()));
            (reconnectFirst ? reconnect : group).run();
            late.run();
            assertEquals(0, starts.get());
            (reconnectFirst ? group : reconnect).run();
            assertEquals(1, starts.get());
            group.run();
            late.run();
            reconnect.run();
            assertEquals(1, starts.get());
        }
    }

    @Test
    void aMissingScatterCallbackCannotStrandPreparationOrRestartItAfterTimeout() {
        var placement = new BingoArrivals();
        var id = UUID.randomUUID();
        var done = placement.placing(List.of(id));
        placement.afterScatter(() -> fail("late countdown"));
        assertTrue(placement.expire());
        done.run();
        placement.depart(id);
        assertFalse(placement.pending(id));
        assertFalse(placement.expire());
        var started = new BingoArrivals();
        started.afterScatter(() -> {});
        assertFalse(started.expire());
    }

    @Test
    void handlesSynchronousEmptyPlacementAndIgnoresCancelledRounds() {
        var arrivals = new BingoArrivals();
        var starts = new AtomicInteger();
        arrivals.placing(List.of()).run();
        arrivals.afterScatter(starts::incrementAndGet);
        assertEquals(1, starts.get());
        var late = arrivals.placing(List.of(UUID.randomUUID()));
        arrivals.afterScatter(starts::incrementAndGet);
        arrivals.cancel();
        late.run();
        assertEquals(1, starts.get());
    }
}
