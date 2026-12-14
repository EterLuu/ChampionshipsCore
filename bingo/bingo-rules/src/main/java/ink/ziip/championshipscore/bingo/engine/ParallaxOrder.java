package ink.ziip.championshipscore.bingo.engine;

import java.util.Random;

/** One team's display-to-cell permutation. The inverse makes each reveal constant time. */
public final class ParallaxOrder {
    private final int[] cells;
    private final int[] positions;

    public ParallaxOrder(int size, long seed, int teamId) {
        cells = new int[size];
        positions = new int[size];
        reveal();
        Random random = new Random(seed + teamId * 7919L);
        for (int i = size - 1; i > 0; i--) swap(i, random.nextInt(i + 1));
    }

    private void swap(int first, int second) {
        int displaced = cells[first];
        cells[first] = cells[second];
        cells[second] = displaced;
        positions[cells[first]] = first;
        positions[displaced] = second;
    }

    public synchronized void settle(int cell) {
        swap(cell, positions[cell]);
    }

    public synchronized void reveal() {
        for (int i = 0; i < cells.length; i++) positions[i] = cells[i] = i;
    }

    public synchronized int[] snapshot() {
        return cells.clone();
    }
}
