package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.UUID;

class BasinFootprintsTest {
    @Test
    void keepsOrdinaryStepsAndThinsCrowdedTrailsIndependently() {
        var budget = new BasinFootprints.TrailBudget();
        UUID runner = UUID.randomUUID();
        assertTrue(budget.admit(runner, 1, 126));
        assertTrue(budget.admit(runner, 2, 127));
        assertFalse(budget.admit(runner, 17, 128));
        assertTrue(budget.admit(UUID.randomUUID(), 17, 128));
        assertTrue(budget.admit(runner, 18, 128));
    }

    @Test
    void continuousSprintingKeepsAllSixtyFourTrailsWithoutThousandsOfDisplays() {
        var budget = new BasinFootprints.TrailBudget();
        var expiry = new ArrayDeque<Integer>();
        int[] steps = new int[64];
        for (int tick = 0; tick < 400; tick++) {
            while (!expiry.isEmpty() && expiry.getFirst() <= tick) expiry.removeFirst();
            for (int i = 0; i < steps.length; i++) {
                if (budget.admit(new UUID(0, i), tick, expiry.size())) {
                    expiry.addLast(tick + 100);
                    steps[i]++;
                }
            }
            assertTrue(expiry.size() <= 512);
        }
        for (int n : steps) assertTrue(n >= 25);
    }
}
