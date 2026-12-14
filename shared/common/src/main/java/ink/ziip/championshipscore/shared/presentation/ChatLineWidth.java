package ink.ziip.championshipscore.shared.presentation;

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
        return text == null ? "" : COLOR_CODES.matcher(text).replaceAll("");
    }

    public static int estimatePixels(String text) {
        String plain = stripColors(text);
        int width = 0;
        for (int i = 0; i < plain.length(); i++) {
            char ch = plain.charAt(i);
            width += charWidth(ch);
        }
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
