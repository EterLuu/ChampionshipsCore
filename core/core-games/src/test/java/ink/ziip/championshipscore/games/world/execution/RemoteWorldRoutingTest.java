package ink.ziip.championshipscore.games.world.execution;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

class RemoteWorldRoutingTest {
    @Test
    void windowsRespectRosterOrderAndBoundLatency() {
        var order = new ArrayList<Integer>();
        var ticks = new ArrayList<Long>();
        for (int start = 0; start < 64; ) {
            int end = RemoteWorldMatch.windowEnd(start, 64, true);
            assertTrue(end - start <= 12 && end > start);
            ticks.add(ticks.size() * RemoteWorldMatch.TEST_ROUTE_BATCH_INTERVAL_TICKS);
            for (int i = start; i < end; i++) order.add(i);
            start = end;
        }
        assertEquals(IntStream.range(0, 64).boxed().toList(), order);
        assertEquals(List.of(0L, 4L, 8L, 12L, 16L, 20L), ticks);
        assertEquals(64, RemoteWorldMatch.windowEnd(0, 64, false));
    }
}
