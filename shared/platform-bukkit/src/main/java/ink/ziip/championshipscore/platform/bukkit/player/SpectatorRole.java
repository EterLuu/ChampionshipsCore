package ink.ziip.championshipscore.platform.bukkit.player;

import net.kyori.adventure.text.format.TextColor;

/** Presentation only. The match retains all authority over participation. */
public enum SpectatorRole {
    NONE(0, 0),
    PLAYING(5, 0),
    RESPAWNING(4, 0xaaaaaa),
    ELIMINATED(3, 0x777777),
    FINISHED(3, 0x999999),
    WAITING(2, 0x999999),
    GUEST(1, 0x888888);

    private final int order;
    private final TextColor color;

    SpectatorRole(int order, int rgb) {
        this.order = order;
        color = rgb == 0 ? null : TextColor.color(rgb);
    }

    public int order() {
        return order;
    }

    public TextColor color() {
        return color;
    }

    public boolean watching() {
        return color != null;
    }
}
