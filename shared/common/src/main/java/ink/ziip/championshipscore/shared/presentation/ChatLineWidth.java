package ink.ziip.championshipscore.shared.presentation;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.regex.Pattern;

/**
 * Estimates rendered pixel width in Minecraft's default chat font (320px box) so broadcast rules
 * and schedule previews stay on a single line without wrapping.
 */
public final class ChatLineWidth {
    public static final int SAFE_SINGLE_LINE_PIXELS = 250;
    private static final Pattern COLOR_CODES =
            Pattern.compile("(?i)&#[0-9a-f]{6}|#[0-9a-f]{6}|[&§][0-9a-fk-orx]");

    private ChatLineWidth() {}

    public static String stripColors(String text) {
        return stripColors(text, ThemePalette.DEFAULT);
    }

    public static String stripColors(String text, ThemePalette theme) {
        var plain = new StringBuilder();
        measure(parse(text, theme), false, plain);
        return plain.toString();
    }

    public static int estimatePixels(String text) {
        return estimatePixels(text, ThemePalette.DEFAULT);
    }

    public static int estimatePixels(String text, ThemePalette theme) {
        return measure(parse(text, theme), false, null);
    }

    /** Reuse an already parsed line when checking a batch against the active renderer. */
    public static boolean fitsSingleLine(Component line) {
        var plain = new StringBuilder();
        int pixels = measure(line, false, plain);
        return !plain.toString().isBlank() && pixels <= SAFE_SINGLE_LINE_PIXELS;
    }

    private static Component parse(String text, ThemePalette theme) {
        if (text == null) return Component.empty();
        if (text.indexOf('<') < 0) return Component.text(text);
        var mini =
                theme.equals(ThemePalette.DEFAULT)
                        ? ThemeRenderer.DEFAULT
                        : ThemeRenderer.create(theme);
        return mini.deserialize(text.replace('§', '&'));
    }

    private static int measure(Component node, boolean inherited, StringBuilder plain) {
        boolean bold =
                switch (node.decoration(TextDecoration.BOLD)) {
                    case TRUE -> true;
                    case FALSE -> false;
                    case NOT_SET -> inherited;
                };
        int width = 0;
        if (node instanceof TextComponent text) {
            String visible = COLOR_CODES.matcher(text.content()).replaceAll("");
            if (plain != null) plain.append(visible);
            for (int i = 0; i < visible.length(); i++)
                width += charWidth(visible.charAt(i)) + (bold ? 1 : 0);
        }
        for (var child : node.children()) width += measure(child, bold, plain);
        return width;
    }

    private static int charWidth(char ch) {
        if (ch == ' ') return 4;
        if (ch > 127) {
            if (ch == '•' || ch == '·') return 4;
            return 9;
        }
        return switch (ch) {
            case '!', ',', '.', ':', ';', 'i', '|' -> 2;
            case '\'', '`', 'l' -> 3;
            case 'I', '[', ']', 't', '"' -> 4;
            case '(', ')', '*', '<', '>', 'f', 'k', '{', '}' -> 5;
            case '@', '~' -> 7;
            default -> 6;
        };
    }
}
