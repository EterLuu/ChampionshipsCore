package ink.ziip.championshipscore.bingo.engine;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.RemixSchedule;

import org.junit.jupiter.api.Test;

import java.util.*;

class ParallaxOrderTest {
    @Test
    void bothPlatformsPreserveTheSeededShuffleAndPreviouslyRevealedCells() {
        for (int size : List.of(9, 16, 25)) {
            var order = new ParallaxOrder(size, 42, 3);
            List<Integer> expected = new ArrayList<>();
            for (int i = 0; i < size; i++) expected.add(i);
            Collections.shuffle(expected, new Random(42 + 3 * 7919L));
            assertArrayEquals(
                    expected.stream().mapToInt(Integer::intValue).toArray(), order.snapshot());
            order.snapshot()[0] = -1;
            for (int i : expected) {
                order.settle(i);
                order.settle(i);
                assertEquals(i, order.snapshot()[i]);
            }
            int[] identity = java.util.stream.IntStream.range(0, size).toArray();
            assertArrayEquals(identity, order.snapshot());
            order.reveal();
            order.settle(1);
            assertArrayEquals(identity, order.snapshot());
        }
    }

    @Test
    void timingIsSharedInTicks() {
        assertEquals(
                new RemixSchedule(3600, 1200),
                RemixSchedule.forRemix(BingoRemix.BLIND).orElseThrow());
        assertEquals(
                new RemixSchedule(6000, 1200),
                RemixSchedule.forRemix(BingoRemix.FINALE).orElseThrow());
        assertEquals(
                new RemixSchedule(4800, 4800),
                RemixSchedule.forRemix(BingoRemix.VARIATION).orElseThrow());
        assertTrue(RemixSchedule.forRemix(BingoRemix.NONE).isEmpty());
    }
}
