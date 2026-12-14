package ink.ziip.championshipscore.platform.bukkit.text;

import static org.junit.jupiter.api.Assertions.*;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.junit.jupiter.api.Test;

class RichMessageFormatTest {
    @Test
    void mixedStylesPreserveUnknownTokensAndLinkArguments() {
        var text =
                "<click:run_command:'/go &a'><bold><#ff6b26>Go <player></bold></click> &aYes §cNo";
        assertEquals(text, LegacyText.translateColorCodes(text));
        var rendered = LegacyText.component(text);
        assertEquals(
                "Go <player> Yes No", PlainTextComponentSerializer.plainText().serialize(rendered));
        assertTrue(rendered.toString().contains("/go &a"));
        assertTrue(
                LegacyText.serialize(rendered).toLowerCase().contains("§x§f§f§6§b§2§6"),
                LegacyText.serialize(rendered));
        assertEquals("RGB", LegacyText.plainText("<gradient:red:blue>RGB</gradient>"));
        assertEquals("§a<player> & text", LegacyText.translateColorCodes("&a<player> & text"));
        assertEquals("hex red", LegacyText.plainText("&#ff6b26hex §cred"));
    }
}
