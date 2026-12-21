package ink.ziip.championshipscore.core.presentation.bingo;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

class BingoRuleTextTest {

    @Test
    void defaultCardUsesTheActualObjectiveAndCoopTakesPrecedence() throws Exception {
        var gui = BundledYaml.load("gui.yml");
        assertEquals(
                List.of("%win-hint%"), gui.getStringList("games.Bingo.menus.card.items.info.lore"));

        var messages = MessageService.global();

        var hints = new HashSet<String>();
        for (var mode : BingoMode.values()) {
            var variant = new BingoVariantRules(mode, BingoDifficulty.NORMAL, 4, BingoRemix.NONE);
            var hint = LegacyText.plainText(BingoRuleText.winHint(messages, variant));
            assertFalse(hint.isBlank());
            assertFalse(hint.contains("card.win_hint"));
            assertFalse(hint.contains("{"));
            assertEquals(mode.linesWin(), hint.contains("4"), hint);
            assertTrue(hints.add(hint), hint);
            var coop = new BingoVariantRules(mode, BingoDifficulty.NORMAL, 4, BingoRemix.COOP);
            assertEquals(messages.tr("card.win_hint.coop"), BingoRuleText.winHint(messages, coop));
            assertEquals(3600, coop.dailyDurationSeconds());
        }
        assertTrue(hints.add(LegacyText.plainText(messages.tr("card.win_hint.coop"))));
    }

    @Test
    void bothVoteMenusDescribeTheActualWeightsAndBaseTime() throws Exception {

        var language = BundledYaml.load("message.yml").getConfigurationSection("games.Bingo");
        assertTrue(language.getString("card.title").startsWith("<accent><bold>"));
        assertTrue(language.getString("board.title").startsWith("<highlight>"));
        var messages = MessageService.global();

        for (var mode : List.of("domination", "speedrun", "quantity", "points", "random")) {
            assertFalse(language.getString("mode." + mode + ".name", "").isBlank());
            assertFalse(language.getStringList("mode." + mode + ".lore").isEmpty());
        }
        for (var difficulty : BingoDifficulty.values()) {
            var id = "card-difficulty." + difficulty.name().toLowerCase(Locale.ROOT);
            assertFalse(language.getString(id + ".name", "").isBlank());
            var lore =
                    BingoRuleText.difficultyLore(messages, difficulty).stream()
                            .map(LegacyText::plainText)
                            .toList();
            var weights =
                    Arrays.stream(difficulty.tierWeights())
                            .mapToObj(Integer::toString)
                            .collect(Collectors.joining(" / "));
            assertTrue(lore.contains(weights), lore.toString());
            assertTrue(
                    lore.stream()
                            .anyMatch(
                                    line ->
                                            line.contains(
                                                    String.valueOf(
                                                            difficulty.durationSeconds() / 60))),
                    lore.toString());
            assertFalse(lore.stream().anyMatch(line -> line.contains("{")), lore.toString());
        }
    }
}
