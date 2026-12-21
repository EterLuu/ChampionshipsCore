package ink.ziip.championshipscore.core.presentation.bingo;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Maps stable task IDs and transport keys to the active, immutable Core message catalog. */
public final class MessageService {
    private static final MessageService INSTANCE = new MessageService();

    private MessageService() {}

    public static MessageService global() {
        return INSTANCE;
    }

    public static String messagePath(String key) {
        String canonical = key.replace("stack_of_64", "full-stack").replace('_', '-');
        if (canonical.startsWith("worker.")) return "server." + canonical;
        if (canonical.equals("spectator.speed.name")
                || canonical.equals("spectator.speed.feedback")) return "spectator.flight-speed";
        if (canonical.startsWith("spectator.")) return canonical;
        return "games.Bingo."
                + switch (canonical) {
                    case "compass.no-teammates" -> "teleport.no-teammates";
                    case "remix.blind-revealed" -> "remix-blind";
                    case "remix.finale-locked" -> "remix-finale";
                    case "remix.variation-refreshed" -> "remix-variation";
                    default -> canonical;
                };
    }

    public boolean has(String key) {
        return MessageConfig.messageLines(messagePath(key)) != null;
    }

    // Protocol 12 and the shared card renderer use zero-based brace tokens.
    // Adapt the template only, before any team, player or time values are inserted.
    private static final java.util.regex.Pattern ARGUMENT =
            java.util.regex.Pattern.compile("%arg([1-9][0-9]{0,8})%");

    public String frozenTemplate(String key) {
        return ARGUMENT.matcher(tr(key))
                .replaceAll(match -> "{" + (Integer.parseInt(match.group(1)) - 1) + "}");
    }

    public String tr(String key, Object... args) {
        String raw = getRaw(key);
        if (raw == null) return key;
        return format(raw, args);
    }

    /**
     * A lang string as an Adventure {@link Component} for item names and lore. Italics are cleared
     * so the text keeps the lang string's own styling rather than the vanilla default for custom
     * items.
     */
    public Component component(String key, Object... args) {
        String template = getRaw(key);
        if (template == null) return Component.text(key);
        var replacements = new HashMap<String, Component>();
        for (int i = 0; args != null && i < args.length; i++) {
            Object value = args[i];
            Component argument =
                    value instanceof Component c
                            ? c
                            : LegacyText.legacyComponent(String.valueOf(value));
            putArgument(replacements, i, argument);
        }
        return ComponentTemplates.render(template, replacements)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /** Named rich arguments retain their translations, styles and literal placeholder text. */
    public Component rich(String key, Map<String, Component> arguments) {
        String raw = getRaw(key);
        return ComponentTemplates.render(raw == null ? key : raw, arguments);
    }

    public List<String> lines(String key, Object... args) {
        var raw = MessageConfig.messageLines(messagePath(key));
        if (raw == null) return List.of(key);
        return raw.stream().map(line -> format(line, args)).toList();
    }

    public static String color(String value) {
        return value == null ? "" : LegacyText.translateColorCodes(value);
    }

    static String format(String raw, Object... args) {
        var replacements = new HashMap<String, String>();
        for (int i = 0; args != null && i < args.length; i++) {
            putArgument(replacements, i, LegacyText.translateLegacy(String.valueOf(args[i])));
        }
        return MessageTemplate.render(color(raw), replacements);
    }

    private static <T> void putArgument(Map<String, T> arguments, int index, T value) {
        arguments.put("%arg" + (index + 1) + "%", value);
        // The shared protocol still accepts brace tokens in frozen templates.
        arguments.put("{" + index + "}", value);
    }

    private String getRaw(String key) {
        var values = MessageConfig.messageLines(messagePath(key));
        return values == null || values.isEmpty() ? null : values.getFirst();
    }
}
