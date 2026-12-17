package ink.ziip.championshipscore.platform.bukkit.map;

import java.util.BitSet;

/** Slider slots are permanent. All other IDs are leased for the lifetime of a channel. */
public final class VirtualMapIds {
    public static final int SLIDER_BASE = 1_100_000;
    private static final int BASE = 1_200_000, LIMIT = 2_000_000;
    private static final BitSet used = new BitSet();
    private static int next;

    private VirtualMapIds() {}

    static synchronized int acquire() {
        int slot = used.nextClearBit(next);
        if (slot >= LIMIT - BASE) slot = used.nextClearBit(0);
        if (slot >= LIMIT - BASE) throw new IllegalStateException("Virtual map pool exhausted");
        used.set(slot);
        next = slot + 1;
        return BASE + slot;
    }

    static synchronized void release(int id) {
        used.clear(id - BASE);
    }
}
