package ink.ziip.championshipscore.core.presentation.bingo;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.support.BundledYaml;

import net.kyori.adventure.text.format.TextColor;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

@org.junit.jupiter.api.extension.ExtendWith(
        ink.ziip.championshipscore.core.config.ConfigurationStateExtension.class)
class MessageServiceTest {

    @Test
    void catalogProvidesAllFrozenTimedRemixAnnouncements() throws Exception {
        var service = MessageService.global();
        assertEquals("%arg2% / ready", MessageService.format("%arg1% / %arg2%", "%arg2%", "ready"));
        org.junit.jupiter.api.Assertions.assertTrue(
                service.frozenTemplate("board.team_score").contains("{4}"));
        org.junit.jupiter.api.Assertions.assertTrue(
                service.frozenTemplate("card.completed_at").contains("{0}"));
        org.junit.jupiter.api.Assertions.assertTrue(
                net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                        .serialize(service.component("card.completed_at", "12:34"))
                        .contains("12:34"));
        for (String key :
                java.util.List.of(
                        "remix.blind-revealed",
                        "remix.finale-locked",
                        "remix.variation-refreshed")) {
            org.junit.jupiter.api.Assertions.assertTrue(service.has(key), key);
            org.junit.jupiter.api.Assertions.assertNotEquals(key, service.tr(key));
        }
    }

    @Test
    void formatsColoursInsertedByArgumentsAsWellAsTheTemplate() {
        String message = MessageService.format("&e获胜者：{0}", "&#123abcAlice");
        assertEquals("获胜者：Alice", LegacyText.plainText(message));
        assertEquals("§e获胜者：§x§1§2§3§a§b§cAlice", message);
    }

    @Test
    void nestedLocalisationArgumentsKeepTheirColour() {
        String family = MessageService.format("&#123abc羊毛");
        String name = MessageService.format("{0}", family);
        assertEquals(TextColor.color(0x123abc), LegacyText.component(name).color());
        assertEquals("羊毛", LegacyText.plainText(name));
    }

    @Test
    void argumentsContainingOtherTokensRemainLiteral() {
        assertEquals(
                "{1} $1\\name / ready",
                MessageService.format("{0} / {1}", "{1} $1\\name", "ready"));
    }

    @Test
    void reloadReplacesOnlyConfiguredTextAndPreservesEmptyOverrides() throws Exception {
        var service = MessageService.global();
        var config = ink.ziip.championshipscore.support.MessageConfigurations.defaults();
        var defaults = BundledYaml.load("message.yml");
        var partial = new YamlConfiguration();
        partial.set("games.Bingo.card.title", "");
        partial.set("games.Bingo.task.family.custom-dye", "Custom");
        partial.set("games.Bingo.teleport.no-teammates", "Nobody");
        partial.set("games.Bingo.mode.points.lore", java.util.List.of("First", "Second %arg1%"));
        config.loadFromConfiguration(partial);
        assertEquals("", service.tr("card.title"));
        assertEquals("Custom", service.tr("task.family.custom_dye"));
        assertEquals("Nobody", service.tr("compass.no_teammates"));
        assertEquals(
                java.util.List.of("First", "Second value"),
                service.lines("mode.points.lore", "value"));
        assertEquals(
                MessageService.color(defaults.getString("games.Bingo.compass.menu-title")),
                service.tr("compass.menu_title"));
        partial.set("games.Bingo.mode.points.lore", "Single");
        partial.set("games.Bingo.card.title", null);
        config.loadFromConfiguration(partial);
        assertEquals(java.util.List.of("Single"), service.lines("mode.points.lore"));
        assertEquals(
                MessageService.color(defaults.getString("games.Bingo.card.title")),
                service.tr("card.title"));
        partial.set("games.Bingo.mode.points.lore", java.util.List.of(7));
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> config.loadFromConfiguration(partial));
        assertEquals(java.util.List.of("Single"), service.lines("mode.points.lore"));
    }
}
