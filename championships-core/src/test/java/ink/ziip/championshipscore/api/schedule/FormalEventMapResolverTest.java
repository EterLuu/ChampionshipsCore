package ink.ziip.championshipscore.api.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class FormalEventMapResolverTest {
    @Test
    void roundSelectionCyclesUpToThreeMapsAndLeavesAnEmptySelectionEmpty() {
        var examples =
                Map.of(
                        List.<String>of(), List.<String>of(),
                        List.of("raft"), List.of("raft", "raft", "raft"),
                        List.of("a", "b"), List.of("a", "b", "a"),
                        List.of("a", "b", "c", "d"), List.of("a", "b", "c"));
        for (var example : examples.entrySet()) {
            assertEquals(
                    example.getValue(),
                    FormalEventMapResolver.cycle(example.getKey(), 3),
                    "selected=" + example.getKey());
        }
    }

    @Test
    void mapsAreFrozenBeforeConfigurationChanges() {
        var configured = new ArrayList<>(List.of("raft"));
        var rounds = FormalEventMapResolver.cycle(configured, 3);
        configured.clear();
        assertEquals(List.of("raft", "raft", "raft"), rounds);
        assertThrows(UnsupportedOperationException.class, () -> rounds.set(0, "other"));
    }

    @Test
    void cycleSupportsOtherRoundCounts() {
        assertEquals(List.of(), FormalEventMapResolver.cycle(List.of("a", "b"), 0));
        assertEquals(
                List.of("a", "b", "a", "b"), FormalEventMapResolver.cycle(List.of("a", "b"), 4));
    }
}
