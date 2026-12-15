package ink.ziip.championshipscore.games.prepare;

import org.bukkit.util.Vector;

/** Inclusive, local WorldEdit endpoints. */
public record StudioRegion(Vector min, Vector max) {
    public static StudioRegion of(Vector a, Vector b) {
        return a == null || b == null
                ? null
                : new StudioRegion(Vector.getMinimum(a, b), Vector.getMaximum(a, b));
    }

    static StudioRegion sized(Vector origin, Vector size) {
        return origin == null || size == null
                ? null
                : of(origin, origin.clone().add(size).subtract(new Vector(1, 1, 1)));
    }

    public Vector size() {
        return max.clone().subtract(min).add(new Vector(1, 1, 1));
    }
}
