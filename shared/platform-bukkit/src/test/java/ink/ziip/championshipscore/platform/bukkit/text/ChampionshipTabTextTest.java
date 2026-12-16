package ink.ziip.championshipscore.platform.bukkit.text;

import static org.junit.jupiter.api.Assertions.*;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.junit.jupiter.api.Test;

class ChampionshipTabTextTest {
    private static Component messageNode(Component node) {
        if (node instanceof net.kyori.adventure.text.TextComponent text
                && text.content().equals("hello")) return node;
        for (Component child : node.children()) {
            Component found = messageNode(child);
            if (found != null) return found;
        }
        return null;
    }

    @Test
    void configurableFormatsPreserveLiteralParametersAndExplicitEmptyTemplates() {
        var format =
                new ink.ziip.championshipscore.shared.presentation.PlayerTextFormat(
                        "[%label%] ",
                        "Game %game%",
                        "&7",
                        "%prefix%%player%",
                        "%player_name% says %message%",
                        "%identity% / %message%");
        assertEquals("[Game %label%] ", ChampionshipTabText.gamePrefix(format, "%label%"));
        assertEquals(
                "[%player%] §7Alice",
                ChampionshipTabText.playerIdentity(format, "%player%", null, false, "Alice"));
        assertEquals(
                "%points% / 4", ChampionshipTabText.teamFooter("%team% / %points%", "%points%", 4));
        var line =
                ChampionshipTabText.chatLine(
                        format,
                        "ignored",
                        "&c",
                        true,
                        "Alice",
                        Component.text("%player_name%"),
                        false);
        assertEquals(
                "Alice says %player_name%",
                PlainTextComponentSerializer.plainText().serialize(line));
        var empty =
                new ink.ziip.championshipscore.shared.presentation.PlayerTextFormat(
                        "", "", "", "", "", "");
        assertEquals("", ChampionshipTabText.playerIdentity(empty, "team", null, false, "Alice"));
        assertEquals(
                "",
                PlainTextComponentSerializer.plainText()
                        .serialize(
                                ChampionshipTabText.chatLine(
                                        empty,
                                        "team",
                                        null,
                                        false,
                                        "Alice",
                                        Component.text("content"),
                                        false)));
    }

    @Test
    void rendersTheSharedCoreAndWorkerFooterContract() {
        assertEquals(
                "§f队伍: §x§f§f§f§5§6§6金队 §f| 积分: 1235",
                ChampionshipTabText.teamFooter(
                        "&f队伍: %team% &f| 积分: %points%", "&#fff566金队", 1234.5D));
        assertEquals(
                "§f当前游戏: §b宾果时速",
                ChampionshipTabText.currentGameFooter("&f当前游戏: &b%game%", "宾果时速"));
        assertEquals(
                "§f队伍: §x§5§5§f§f§f§f青队",
                ChampionshipTabText.dailyTeamFooter("&f队伍: %team%", "&#55ffff青队"));
        assertEquals(
                "§x§b§a§b§a§b§a[§x§f§f§f§5§6§6王牌竞速§x§b§a§b§a§b§a]§r ",
                ChampionshipTabText.gamePrefix("王牌竞速"));
    }

    @Test
    void colorsOnlyActivePlayersAndResetsEveryoneElse() {
        assertEquals("§x§f§f§f§5§6§6", ChampionshipTabText.playerNameColor("&#fff566", true));
        assertEquals("§x§e§d§e§d§e§d", ChampionshipTabText.playerNameColor("&#fff566", false));
        assertEquals("§x§e§d§e§d§e§d", ChampionshipTabText.playerNameColor(null, true));
    }

    @Test
    void sharesTheWholeTabIdentityWithJoinMessages() {
        assertEquals(
                "§x§b§a§b§a§b§a[§x§f§f§5§5§5§5红队§x§b§a§b§a§b§a]§r §x§f§f§5§5§5§5Player§r",
                ChampionshipTabText.playerIdentity("&#ff5555红队", "&#ff5555", true, "Player"));
        assertEquals(
                "§x§b§a§b§a§b§a[§a大厅§x§b§a§b§a§b§a]§r §x§e§d§e§d§e§dPlayer§r",
                ChampionshipTabText.playerIdentity("&a大厅", "&#ff5555", false, "Player"));
    }

    @Test
    void chatShowsPlayerNameBeforeTeamAndPreservesMessageStyle() {
        Component message =
                Component.text("hello", net.kyori.adventure.text.format.NamedTextColor.GREEN);
        Component chat =
                ChampionshipTabText.chatLine("&#ff5555红队", "&#ff5555", true, "Player", message);
        assertEquals(
                "Player «红队» » hello", PlainTextComponentSerializer.plainText().serialize(chat));
        assertEquals(message.color(), messageNode(chat).color());
        assertEquals(
                "Viewer «旁观» » hello",
                PlainTextComponentSerializer.plainText()
                        .serialize(
                                ChampionshipTabText.chatLine(
                                        "旁观", null, false, "Viewer", message)));
    }

    @Test
    void dailyChatKeepsItsLabelBeforeThePlayerName() {
        Component message =
                Component.text("hello", net.kyori.adventure.text.format.NamedTextColor.GREEN);
        for (String label : java.util.List.of("红队", "大厅", "激光方盒")) {
            Component chat =
                    new PlayerPresentation(label, "&c", true, true).chatLine("Player", message);
            assertEquals(
                    "[" + label + "] Player » hello",
                    PlainTextComponentSerializer.plainText().serialize(chat));
            assertEquals(message.color(), messageNode(chat).color());
        }
    }

    @Test
    void userNamesAndChatAreLiteralEvenWithSemanticTags() {
        var line =
                ChampionshipTabText.chatLine(
                        "<red>Team", null, false, "<brand>", Component.text("<prefix:cc>"));
        assertEquals(
                "<brand> «<red>Team» » <prefix:cc>",
                PlainTextComponentSerializer.plainText().serialize(line));
    }
}
