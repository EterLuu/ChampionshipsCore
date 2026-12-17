package ink.ziip.championshipscore.platform.bukkit.scoreboard;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.format.TextColor;

import org.bukkit.Color;
import org.jetbrains.annotations.Nullable;

/** Minecraft team palette and explicit RGB values used by equipment and displays. */
public final class TeamColors {
    private TeamColors() {}

    /** Team imports store either RGB or a standalone formatting prefix. */
    public static @Nullable TextColor parse(@Nullable String code) {
        if (code == null || code.isBlank()) return null;
        String value = code.length() == 6 ? "#" + code : code;
        if (value.startsWith("#") && value.length() == 7) return TextColor.fromHexString(value);
        // Give a standalone style a glyph so Adventure retains its colour.
        return LegacyText.legacyComponent(code + " ").color();
    }

    public static Color fromHex(String hexColor) {
        TextColor color = parse(hexColor);
        return color == null ? Color.BLACK : Color.fromRGB(color.value());
    }

    public static String[] names() {
        return new String[] {
            "white", "orange", "magenta", "light_blue", "yellow", "lime",
            "pink", "gray", "light_gray", "cyan", "purple", "blue",
            "brown", "green", "red", "black"
        };
    }
}
