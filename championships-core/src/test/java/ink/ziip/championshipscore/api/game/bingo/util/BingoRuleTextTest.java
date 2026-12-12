package ink.ziip.championshipscore.api.game.bingo.util;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.BingoDifficulty;
import ink.ziip.championshipscore.protocol.BingoMode;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.BingoVariantRules;
import ink.ziip.championshipscore.support.BingoMessages;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

class BingoRuleTextTest {
    @TempDir Path directory;

    @Test
    void defaultCardUsesTheActualObjectiveAndCoopTakesPrecedence() throws Exception {
        var gui =
                YamlConfiguration.loadConfiguration(Path.of("src/main/resources/gui.yml").toFile());
        assertEquals(
                List.of("%win-hint%"), gui.getStringList("games.bingo.menus.card.items.info.lore"));
        for (var locale : List.of("zh_CN", "en_US")) {
            var messages = BingoMessages.open(directory, locale);
            try {
                var hints = new HashSet<String>();
                for (var mode : BingoMode.values()) {
                    var variant =
                            new BingoVariantRules(mode, BingoDifficulty.NORMAL, 4, BingoRemix.NONE);
                    var hint = LegacyText.plainText(BingoRuleText.winHint(messages, variant));
                    assertFalse(hint.isBlank());
                    assertFalse(hint.contains("card.win_hint"));
                    assertFalse(hint.contains("{"));
                    assertEquals(mode.linesWin(), hint.contains("4"), hint);
                    assertTrue(hints.add(hint), hint);
                    var coop =
                            new BingoVariantRules(mode, BingoDifficulty.NORMAL, 4, BingoRemix.COOP);
                    assertEquals(
                            messages.tr("card.win_hint.coop"),
                            BingoRuleText.winHint(messages, coop));
                    assertEquals(3600, coop.dailyDurationSeconds());
                }
                assertTrue(hints.add(LegacyText.plainText(messages.tr("card.win_hint.coop"))));
            } finally {
                messages.close();
            }
        }
    }

    @Test
    void bothVoteMenusDescribeTheActualWeightsAndBaseTime() throws Exception {
        for (var locale : List.of("zh_CN", "en_US")) {
            var language =
                    YamlConfiguration.loadConfiguration(
                            Path.of("src/main/resources/bingo/lang/" + locale + ".yml").toFile());
            var messages = BingoMessages.open(directory, locale);
            try {
                for (var mode : List.of("domination", "speedrun", "quantity", "points", "random")) {
                    assertFalse(language.getString("mode." + mode + ".name", "").isBlank());
                    assertFalse(language.getStringList("mode." + mode + ".lore").isEmpty());
                }
                for (var difficulty : BingoDifficulty.values()) {
                    var id = "card_difficulty." + difficulty.name().toLowerCase(Locale.ROOT);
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
                                                                    difficulty.durationSeconds()
                                                                            / 60))),
                            lore.toString());
                    assertFalse(
                            lore.stream().anyMatch(line -> line.contains("{")), lore.toString());
                }
            } finally {
                messages.close();
            }
        }
    }
}
