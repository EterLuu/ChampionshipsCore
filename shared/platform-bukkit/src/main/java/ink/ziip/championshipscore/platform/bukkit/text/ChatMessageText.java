package ink.ziip.championshipscore.platform.bukkit.text;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.permissions.Permissible;

/** Shared permission check and legacy-code parsing for public chat on Core and game workers. */
public final class ChatMessageText {
    private ChatMessageText() {}

    public record Sender(
            org.bukkit.entity.Player connection,
            String name,
            PlayerPresentation presentation,
            boolean formatting) {
        public Component format(Component text) {
            return ChatMessageText.format(formatting, text);
        }

        public Component line(Component text) {
            return presentation.chatLine(name, format(text));
        }
    }

    public static Sender capture(org.bukkit.entity.Player player, PlayerPresentation presentation) {
        return new Sender(player, player.getName(), presentation, allowed(player));
    }

    private static boolean allowed(Permissible sender) {
        return sender.hasPermission("cc.admin") || sender.hasPermission("cc.refuge");
    }

    public static Component format(Permissible sender, Component message) {
        return format(allowed(sender), message);
    }

    private static Component format(boolean formatting, Component message) {
        if (!formatting) return message;
        return LegacyText.legacyComponent(
                        PlainTextComponentSerializer.plainText().serialize(message))
                .colorIfAbsent(NamedTextColor.WHITE);
    }
}
