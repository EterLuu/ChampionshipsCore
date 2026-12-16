package ink.ziip.championshipscore.platform.bukkit.text;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shared formatting rules for Core and Folia workers that render the same configured text. */
public final class LegacyText {
    private static final Pattern EXPLICIT_HEX_COLOR = Pattern.compile("&#([a-fA-F0-9]{6})");
    private static final Pattern LEGACY_HEX_COLOR = Pattern.compile("(?<!&)#([a-fA-F0-9]{6})");
    private static final String COLOR_CODE_CHARS = "0123456789AaBbCcDdEeFfKkLlMmNnOoRrXx";
    private static final char SECTION = '§';
    private static final LegacyComponentSerializer SECTION_SERIALIZER =
            LegacyComponentSerializer.builder()
                    .character(SECTION)
                    .hexColors()
                    .useUnusualXRepeatedCharacterHexFormat()
                    .build();

    private LegacyText() {}

    /** Serializes trusted templates for legacy String consumers. */
    public static String translateColorCodes(String message) {
        return translateColorCodes(message, RichMessageFormat.active());
    }

    public static String translateColorCodes(String message, RichMessageFormat format) {
        if (!RichMessageFormat.rich(message)) return translateLegacy(message);
        // A standalone style has no glyph for Adventure to serialize. Retain it for concatenation.
        String rendered = serialize(format.parse(message));
        if (rendered.isEmpty() && message.endsWith(">")) {
            String styled = serialize(format.parse(message + " "));
            return styled.endsWith(" ") ? styled.substring(0, styled.length() - 1) : styled;
        }
        return rendered;
    }

    public static String translateLegacy(String message) {
        message = expandHexColors(message, EXPLICIT_HEX_COLOR);
        message = expandHexColors(message, LEGACY_HEX_COLOR);
        char[] chars = message.toCharArray();
        for (int index = 0; index + 1 < chars.length; index++) {
            if (chars[index] == '&' && COLOR_CODE_CHARS.indexOf(chars[index + 1]) >= 0) {
                chars[index] = SECTION;
                chars[index + 1] = Character.toLowerCase(chars[index + 1]);
            }
        }
        return new String(chars);
    }

    private static final Pattern SECTION_HEX = Pattern.compile("(?i)§x((?:§[0-9a-f]){6})");
    private static final Pattern SECTION_CODE = Pattern.compile("(?i)§([0-9a-fk-or])");

    public static String untranslateColorCodes(String text) {
        String compact =
                SECTION_HEX
                        .matcher(text)
                        .replaceAll(match -> "&#" + match.group(1).replace("§", ""));
        return SECTION_CODE.matcher(compact).replaceAll("&$1");
    }

    /** Converts configured legacy text into an Adventure component. */
    public static Component component(String text) {
        return RichMessageFormat.component(text);
    }

    public static Component legacyComponent(String text) {
        if (text == null || text.isEmpty()) return Component.empty();
        return SECTION_SERIALIZER.deserialize(translateLegacy(text));
    }

    /** Configured colours take precedence over the renderer's default colour. */
    public static Component component(String text, TextColor fallbackColor) {
        return component(text).colorIfAbsent(fallbackColor);
    }

    /** Plain text for editable fields: remove both ampersand and section-sign formatting. */
    public static String plainText(String text) {
        return PlainTextComponentSerializer.plainText().serialize(component(text));
    }

    public static Component plainComponent(String text) {
        return Component.text(plainText(text));
    }

    /** Retains exact colours when a component is inserted into a legacy text template. */
    public static String serialize(Component component) {
        return SECTION_SERIALIZER.serialize(component);
    }

    /** Rounds scoreboard points exactly as the Core placeholders do. */
    public static String formatPoints(double points) {
        return BigDecimal.valueOf(points).setScale(0, RoundingMode.HALF_UP).toPlainString();
    }

    private static String expandHexColors(String message, Pattern pattern) {
        Matcher matcher = pattern.matcher(message);
        StringBuffer expanded = new StringBuffer();
        while (matcher.find()) {
            StringBuilder replacement = new StringBuilder("&x");
            for (char digit : matcher.group(1).toCharArray()) replacement.append('&').append(digit);
            matcher.appendReplacement(expanded, Matcher.quoteReplacement(replacement.toString()));
        }
        matcher.appendTail(expanded);
        return expanded.toString();
    }
}
