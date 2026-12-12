package ink.ziip.championshipscore.bingo.engine;

import java.util.function.IntPredicate;

/** Completed cells keep their identity. Remaining cells consume the frozen batch in card order. */
public final class Variation {
    private Variation() {}

    @FunctionalInterface
    public interface Replacement {
        void apply(int cell, int batchIndex);
    }

    public static int replaceOpen(int size, IntPredicate closed, Replacement replacement) {
        int index = 0;
        for (int cell = 0; cell < size; cell++) {
            if (!closed.test(cell)) replacement.apply(cell, index++);
        }
        return index;
    }
}
