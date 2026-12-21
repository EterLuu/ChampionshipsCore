package ink.ziip.championshipscore.platform.bukkit.bingo.presentation;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class BingoMilestonesTest {
    @Test
    void simultaneousCrossingsAreOneCueAndCompletionSilencesFutureObservations() {
        var layout = new BingoMilestones();
        var seen = new ArrayList<BingoMilestones.Step>();
        var first = layout.observe(UUID.randomUUID(), seen::add);
        var other = layout.observe(UUID.randomUUID(), seen::add);
        for (int count : List.of(1, 4, 5, 6, 7)) first.measure(0, count, 7, false);
        first.measure(1, 19, 20, false);
        first.measure(1, 10, 20, false);
        first.measure(1, 20, 20, false);
        first.measure(1, 18, 20, false);
        first.measure(2, 4, 4, true);
        first.measure(2, 2, 4, true);
        other.measure(2, 2, 4, true);
        first.measure(3, 1_073_741_824, Integer.MAX_VALUE, false);
        first.measure(3, 2_000_000_000, Integer.MAX_VALUE, false);
        assertEquals(
                List.of(19, 2, 1_073_741_824, 2_000_000_000),
                seen.stream().map(BingoMilestones.Step::done).toList());
    }
}
