package ink.ziip.championshipscore.platform.bukkit.text;

import static org.junit.jupiter.api.Assertions.*;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.junit.jupiter.api.Test;

class RichMessageFormatTest {
    @Test
    void mixedStylesPreserveUnknownTokensAndLinkArguments() {
        var text =
                "<click:run_command:'/go &a'><bold><#ff6b26>Go <player></bold></click> &aYes §cNo";
        assertEquals(
                LegacyText.serialize(LegacyText.component(text)),
                LegacyText.translateColorCodes(text));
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

    @Test
    void semanticStylesInsertComponentsAndSerializeForStringConsumers() {
        for (String tag :
                java.util.List.of(
                        "<primary>",
                        "<brand>",
                        "<prefix:team>",
                        "<bold>",
                        "<b>",
                        "<st>",
                        "<#abcdef>")) assertTrue(RichMessageFormat.rich(tag), tag);
        assertEquals(
                "§x§e§d§e§d§e§d你好 §x§f§f§f§5§6§6%player%§x§e§d§e§d§e§d 的聊天",
                LegacyText.translateColorCodes("<primary>你好 <highlight>%player%</highlight> 的聊天"));
        assertEquals("§x§e§d§e§d§e§d", LegacyText.translateColorCodes("<primary>"));
        assertEquals(
                "[CC] [管理] [游戏大厅] [队伍] [观战] [赛事] [地图工坊] Team!",
                LegacyText.plainText(
                        "<prefix:cc><prefix:admin><prefix:daily><prefix:team><prefix:spectator><prefix:event><prefix:studio>§x§a§b§c§d§e§fTeam<primary>!"));
    }
}
