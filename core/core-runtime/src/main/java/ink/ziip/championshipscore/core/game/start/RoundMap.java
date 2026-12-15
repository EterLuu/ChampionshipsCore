package ink.ziip.championshipscore.core.game.start;

import java.util.List;
import java.util.Objects;

/** A formal round has fixed runtime copies. Internal arenas share one of those copies. */
public record RoundMap(String name, ArenaSelection copies, ArenaSelection arenas) {
    public RoundMap {
        Objects.requireNonNull(name);
        Objects.requireNonNull(arenas);
        if (!copies.isExplicit())
            throw new IllegalArgumentException("A round needs a resolved copy");
    }

    public static RoundMap single(String name) {
        return new RoundMap(name, new ArenaSelection(List.of(0)), ArenaSelection.auto());
    }

    public boolean uses(String map, int copyIndex) {
        return name.equalsIgnoreCase(map) && copies.indices().contains(copyIndex);
    }
}
