package ink.ziip.championshipscore.platform.bukkit.lifecycle;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class ResourceCleanupTest {
    @Test
    void cleanupContinuesAndPreservesFailures() {
        var steps = new ArrayList<Integer>();
        var first = new IllegalStateException();
        var later = new IllegalArgumentException();
        var thrown =
                assertThrows(
                        RuntimeException.class,
                        () ->
                                ResourceCleanup.run(
                                        () -> {
                                            steps.add(1);
                                            throw first;
                                        },
                                        () -> steps.add(2),
                                        () -> {
                                            steps.add(3);
                                            throw later;
                                        },
                                        () -> steps.add(4)));
        assertEquals(List.of(1, 2, 3, 4), steps);
        assertSame(first, thrown);
        assertArrayEquals(new Throwable[] {later}, thrown.getSuppressed());
    }
}
