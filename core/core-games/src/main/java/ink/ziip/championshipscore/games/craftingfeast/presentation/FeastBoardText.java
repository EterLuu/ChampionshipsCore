package ink.ziip.championshipscore.games.craftingfeast.presentation;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * Lays out kitchen board rows with one text flush left and one flush right. A text display knows
 * only one alignment per sign, so the gap is filled with spaces measured in the client's default
 * font: a plain space is 4 pixels wide and a bold one 5, which together reach any gap from 12 up.
 */
public final class FeastBoardText {
    private static final int SPACE = 4;
    private static final int BOLD_SPACE = 5;

    private FeastBoardText() {}

    /**
     * One row exactly {@code width} pixels wide, or the two texts a space apart if they fill it.
     */
    public static String row(String left, String right, int width) {
        return left + "<reset>" + gap(width - width(left) - width(right)) + right;
    }

    private static String gap(int pixels) {
        int bold = Math.floorMod(pixels, SPACE);
        int plain = (pixels - bold * BOLD_SPACE) / SPACE;
        if (pixels < SPACE || plain < 0) return " ".repeat(Math.max(1, pixels / SPACE));
        return " ".repeat(plain) + (bold == 0 ? "" : "<bold>" + " ".repeat(bold) + "</bold>");
    }

    /** Rendered width in pixels, without the last glyph's trailing column being removed. */
    public static int width(String text) {
        return width(LegacyText.component(text), false);
    }

    private static int width(Component component, boolean inheritedBold) {
        boolean bold =
                switch (component.decoration(TextDecoration.BOLD)) {
                    case TRUE -> true;
                    case FALSE -> false;
                    case NOT_SET -> inheritedBold;
                };
        int width = 0;
        if (component instanceof TextComponent text)
            width +=
                    text.content().codePoints().map(glyph -> advance(glyph) + (bold ? 1 : 0)).sum();
        for (Component child : component.children()) width += width(child, bold);
        return width;
    }

    /** Advance widths of the vanilla default font, for the characters the boards use. */
    private static int advance(int glyph) {
        return switch (glyph) {
            case '!', '\'', ',', '.', ':', ';', 'i', '|', '·' -> 2;
            case '`', 'l', '•' -> 3;
            case ' ', '"', '(', ')', '*', 'I', '[', ']', 't', '{', '}' -> 4;
            case '<', '>', 'f', 'k' -> 5;
            case '@', '~', '✔' -> 7;
            case '★', '✦', '…' -> 8;
            default -> glyph >= 0x3001 && glyph <= 0xff5e ? 9 : 6;
        };
    }
}
