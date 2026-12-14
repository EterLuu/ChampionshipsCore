package ink.ziip.championshipscore.api.game.framework;

import ink.ziip.championshipscore.api.game.model.GameStageEnum;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.function.BiPredicate;

public final class SpatialTriggerTrait implements MechanicTrait<GameStageEnum> {
    public boolean inside(Location at, Vector min, Vector max) {
        return at != null && min != null && max != null && at.toVector().isInAABB(min, max);
    }

    public boolean below(Location at, double y) {
        return at.getY() < y;
    }

    public boolean atOrBelow(Location at, double y) {
        return at.getY() <= y;
    }

    /** Ordered checkpoints and overlapping pads preserve the map's first-match rule. */
    public <T, L> T first(L at, Iterable<T> regions, BiPredicate<T, L> contains) {
        for (T region : regions) if (contains.test(region, at)) return region;
        return null;
    }
}
