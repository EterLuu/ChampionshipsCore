package ink.ziip.championshipscore.loadtest;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;

class WorldLoadTestPluginTest {
    @Test
    void lateSpawnsAndCleanupCallbacksAreFenced() {
        var work = new WorldLoadTestPlugin.RunWork();
        var queue = new ArrayDeque<Runnable>();
        var generation = new AtomicInteger(1);
        work.dispatch(queue::add, () -> generation.get() == 1, () -> fail("late spawn"));
        var entity = work.claim();
        var ticket = work.claim();
        assertFalse(work.drained());
        generation.incrementAndGet();
        queue.remove().run();
        entity.run();
        entity.run();
        assertFalse(work.drained());
        ticket.run();
        assertTrue(work.drained());
        assertThrows(
                IllegalStateException.class,
                () ->
                        work.dispatch(
                                r -> {
                                    throw new IllegalStateException();
                                },
                                () -> true,
                                () -> {}));
        assertTrue(work.drained());
    }
}
