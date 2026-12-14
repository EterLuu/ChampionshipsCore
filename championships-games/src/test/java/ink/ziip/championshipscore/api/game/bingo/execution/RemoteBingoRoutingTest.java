package ink.ziip.championshipscore.api.game.bingo.execution;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

class RemoteBingoRoutingTest {
    @Test
    void windowsRespectRosterOrderAndBoundLatency() {
        var order = new ArrayList<Integer>();
        var ticks = new ArrayList<Long>();
        for (int start = 0; start < 64; ) {
            int end = RemoteBingoMatch.windowEnd(start, 64, true);
            assertTrue(end - start <= 12 && end > start);
            ticks.add(ticks.size() * RemoteBingoMatch.TEST_ROUTE_BATCH_INTERVAL_TICKS);
            for (int i = start; i < end; i++) order.add(i);
            start = end;
        }
        assertEquals(IntStream.range(0, 64).boxed().toList(), order);
        assertEquals(List.of(0L, 4L, 8L, 12L, 16L, 20L), ticks);
        assertEquals(64, RemoteBingoMatch.windowEnd(0, 64, false));
    }
}
