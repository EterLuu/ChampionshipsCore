package ink.ziip.championshipscore.platform.bukkit.player;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/** A per-viewer preference. It never grants visibility to a player denied by the game. */
public enum SpectatorView {
    DIM,
    HIDDEN,
    FULL;

    private static final NamespacedKey KEY =
            NamespacedKey.fromString("championshipscore:spectator_view");

    public enum Detail {
        NONE,
        BODY,
        LABEL
    }

    public Detail detail(double distanceSquared) {
        if (this == HIDDEN || distanceSquared < 4 || distanceSquared > 1024) return Detail.NONE;
        return distanceSquared <= 256 ? Detail.LABEL : Detail.BODY;
    }

    public static int buttonSlot(int preferred, java.util.Set<Integer> reserved) {
        if (preferred >= 0 && preferred <= 8 && !reserved.contains(preferred)) return preferred;
        return java.util.stream.IntStream.of(3, 6, 5, 4, 2, 7, 8, 1, 0)
                .filter(slot -> !reserved.contains(slot))
                .findFirst()
                .orElseThrow();
    }

    public static SpectatorView read(Player player) {
        var value = player.getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
        for (var mode : values()) if (mode.name().equals(value)) return mode;
        return DIM;
    }

    public static SpectatorView cycle(Player player) {
        var next =
                switch (read(player)) {
                    case DIM -> HIDDEN;
                    case HIDDEN -> FULL;
                    case FULL -> DIM;
                };
        player.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, next.name());
        return next;
    }
}
