package ink.ziip.championshipscore.games.frosthunter.model;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.stream.IntStream;

class HuntRingTest {
    @ParameterizedTest
    @ValueSource(ints = {2, 3, 12, 16})
    void oneCycleWithReciprocalHuntersAndPrey(int count) {
        var ids = IntStream.range(0, count).boxed().toList();
        var ring = HuntRing.shuffled(ids, new Random(42));
        var seen = new HashSet<Integer>();
        int team = 0;
        for (int i = 0; i < count; i++) {
            assertTrue(seen.add(team));
            int prey = ring.prey(team);
            assertNotEquals(team, prey);
            assertEquals(team, ring.hunter(prey));
            assertTrue(ring.opponents(prey, team));
            team = prey;
        }
        assertEquals(0, team);
        assertEquals(Set.copyOf(ids), seen);
        assertThrows(UnsupportedOperationException.class, () -> ring.order().clear());
    }

    @Test
    void threeToTwoToOneAndZero() {
        var ring = new HuntRing(List.of(5, 8, 11));
        var two = ring.without(List.of(8));
        assertEquals(List.of(5), two.changedTargetsSince(ring));
        assertEquals(11, two.prey(5));
        assertEquals(11, two.hunter(5));
        assertEquals(5, two.hunter(11));
        assertEquals(5, two.prey(11));
        assertNull(two.prey(8));
        var alone = two.without(Set.of(5));
        assertEquals(List.of(11), alone.changedTargetsSince(two));
        assertNull(alone.prey(11));
        assertNull(alone.hunter(11));
        assertTrue(alone.without(List.of(11)).order().isEmpty());
    }

    @Test
    void simultaneousChainsAcrossWraparoundAreOrderIndependent() {
        var ring = new HuntRing(IntStream.range(0, 16).boxed().toList());
        var wiped = List.of(15, 0, 1, 2, 5, 6, 8);
        var after = ring.without(wiped);
        assertEquals(after, ring.without(wiped.reversed()));
        var sequential = ring;
        for (int t : wiped) sequential = sequential.without(Set.of(t));
        assertEquals(after, sequential);
        assertEquals(List.of(4, 7, 14), after.changedTargetsSince(ring));
        assertEquals(3, after.prey(14));
        assertEquals(14, after.hunter(3));
        assertEquals(7, after.prey(4));
        assertEquals(9, after.prey(7));
        assertThrows(IllegalArgumentException.class, () -> new HuntRing(List.of(1, 2, 1)));
    }
}
