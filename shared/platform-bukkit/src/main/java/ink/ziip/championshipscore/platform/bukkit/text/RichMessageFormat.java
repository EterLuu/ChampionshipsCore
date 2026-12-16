package ink.ziip.championshipscore.platform.bukkit.text;

import ink.ziip.championshipscore.shared.presentation.ThemePalette;
import ink.ziip.championshipscore.shared.presentation.ThemeRenderer;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;

import java.util.Locale;
import java.util.regex.Pattern;

/** Parse trusted display templates only. Substitute user data as components after parsing. */
public final class RichMessageFormat {
    public static final RichMessageFormat DEFAULT = new RichMessageFormat(ThemePalette.DEFAULT);
    private static volatile RichMessageFormat active = DEFAULT;
    private final ThemePalette theme;
    private final MiniMessage mini;

    public RichMessageFormat(ThemePalette theme) {
        this.theme = theme;
        mini =
                theme.equals(ThemePalette.DEFAULT)
                        ? ThemeRenderer.DEFAULT
                        : ThemeRenderer.create(theme);
    }

    public ThemePalette theme() {
        return theme;
    }

    public static RichMessageFormat active() {
        return active;
    }

    public static void install(RichMessageFormat format) {
        active = java.util.Objects.requireNonNull(format);
    }

    private static final Pattern TAG =
            Pattern.compile("<!?([a-zA-Z0-9_-]+|#[a-fA-F0-9]{6})(?=[:/>])");
    private static final Pattern TOKEN =
            Pattern.compile(
                    "(?i)<(?:[^<>'\"]|'[^']*'|\"[^\"]*\")*>|[&§]x(?:[&§][0-9a-f]){6}|[&§]?#[0-9a-f]{6}|[&§][0-9a-fk-or]");
    private static final String[] CODES = {
        "black",
        "dark_blue",
        "dark_green",
        "dark_aqua",
        "dark_red",
        "dark_purple",
        "gold",
        "gray",
        "dark_gray",
        "blue",
        "green",
        "aqua",
        "red",
        "light_purple",
        "yellow",
        "white",
        "obfuscated",
        "bold",
        "strikethrough",
        "underlined",
        "italic",
        "reset"
    };

    public static boolean rich(String text) {
        if (text == null || text.indexOf('<') < 0) return false;
        var matcher = TAG.matcher(text);
        while (matcher.find()) {
            var name = matcher.group(1).toLowerCase(Locale.ROOT);
            if (name.startsWith("#") || DEFAULT.mini.tags().has(name)) return true;
        }
        return false;
    }

    public static Component component(String text) {
        return active.parse(text);
    }

    public Component parse(String text) {
        if (text == null || text.isEmpty()) return Component.empty();
        if (!rich(text)) return LegacyText.legacyComponent(text);
        // Leave tag arguments (including URLs and command arguments) byte-for-byte intact.
        String converted =
                TOKEN.matcher(text)
                        .replaceAll(
                                match -> {
                                    String token = match.group();
                                    if (token.startsWith("<"))
                                        return java.util.regex.Matcher.quoteReplacement(token);
                                    if (token.length() == 14)
                                        return "<#"
                                                + token.substring(2)
                                                        .replace("&", "")
                                                        .replace("§", "")
                                                + ">";
                                    if (token.length() == 7) return "<" + token + ">";
                                    if (token.length() == 8) return "<" + token.substring(1) + ">";
                                    return "<"
                                            + CODES[
                                                    "0123456789abcdefklmnor"
                                                            .indexOf(
                                                                    Character.toLowerCase(
                                                                            token.charAt(1)))]
                                            + ">";
                                });
        try {
            return mini.deserialize(converted);
        } catch (IllegalArgumentException malformed) {
            return LegacyText.legacyComponent(text);
        }
    }
}
