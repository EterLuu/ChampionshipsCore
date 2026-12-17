package ink.ziip.championshipscore.core.config.manager;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

class GameIntroductionsTest {
    @Test
    void votingDefaultsAndOptOut() throws Exception {
        var yaml = document();
        var defaults = GameIntroductions.VotingSettings.DEFAULT;
        assertEquals(defaults, GameIntroductions.parse(yaml).voting());
        yaml.set("voting", null);
        assertEquals(defaults, GameIntroductions.parse(yaml).voting());
        yaml.set("voting.duration-seconds", 4);
        yaml.set("voting.blind-final-seconds", -1);
        assertEquals(defaults, GameIntroductions.parse(yaml).voting());
        yaml.set("voting.duration-seconds", 5);
        yaml.set("voting.blind-final-seconds", 0);
        assertEquals(
                new GameIntroductions.VotingSettings(5, 0), GameIntroductions.parse(yaml).voting());
    }

    private static YamlConfiguration document() throws Exception {
        var yaml = new YamlConfiguration();
        try (var in = GameIntroductionsTest.class.getResourceAsStream("/rules.yml")) {
            yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return yaml;
    }

    @Test
    void pacingDefaultsRemainCompatibleWithUnmodifiedVersionTwoFiles() throws Exception {
        var doc = document();
        assertEquals(
                new GameIntroductions.Pacing(10, 5, 12), GameIntroductions.parse(doc).pacing());
        for (String key :
                List.of(
                        "opening-countdown-seconds",
                        "inter-round-countdown-seconds",
                        "arena-preparation-seconds")) doc.set("schedule." + key, null);
        assertEquals(
                new GameIntroductions.Pacing(10, 5, 12), GameIntroductions.parse(doc).pacing());
        doc.set("schedule.opening-countdown-seconds", 14);
        doc.set("schedule.inter-round-countdown-seconds", 8);
        doc.set("schedule.arena-preparation-seconds", 9);
        assertEquals(new GameIntroductions.Pacing(14, 8, 9), GameIntroductions.parse(doc).pacing());
        doc.set("schedule.inter-round-countdown-seconds", -1);
        assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
    }

    @Test
    void versionHeaderIsRequired() throws Exception {
        var yaml = document();
        assertEquals(2, yaml.getInt("dont-edit-this.version"));
        yaml.set("dont-edit-this.version", 1);
        assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(yaml));
        yaml.set("dont-edit-this", null);
        assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(yaml));
    }

    @Test
    void everyGameHasFourUniformIndependentSections() throws Exception {
        var doc = document();
        var rules = GameIntroductions.parse(doc);
        for (var game : GameTypeEnum.values()) {
            var pages = rules.sections(game);
            assertEquals(4, pages.size(), game.name());
            for (int n = 0; n < 4; n++) {
                var page = pages.get(n);
                assertTrue(page.getFirst().endsWith((n + 1) + "/4"));
                String expectedPrefix =
                        ink.ziip.championshipscore.platform.bukkit.text.LegacyText
                                .translateColorCodes("<accent>• <primary>");
                assertTrue(
                        page.stream()
                                .skip(1)
                                .allMatch(
                                        s ->
                                                ink.ziip.championshipscore.platform.bukkit.text
                                                        .LegacyText.translateColorCodes(s)
                                                        .startsWith(expectedPrefix)));
            }
        }
        doc.set("games.SkyWars.goal", List.of("新版介绍"));
        assertFalse(rules.sections(GameTypeEnum.SkyWars).toString().contains("新版介绍"));
        assertFalse(rules.sections(GameTypeEnum.SkyWars).toString().contains("乐魂"));
        assertTrue(rules.sections(GameTypeEnum.SkyBlockle).toString().contains("乐魂"));
        assertThrows(
                UnsupportedOperationException.class,
                () -> rules.sections(GameTypeEnum.Bingo).getFirst().clear());
    }

    @Test
    void announcementsAreFramedOnceAndValidatedBeforePublication() throws Exception {
        var doc = document();
        var rules = GameIntroductions.parse(doc);
        var border = doc.getString("schedule.border");
        for (var game : GameTypeEnum.values()) {
            for (var lines :
                    List.of(
                            rules.scheduleIntroduction(game),
                            rules.schedulePoints(game),
                            rules.nextRoundSoon())) {
                assertEquals(border, lines.getFirst());
                assertEquals(border, lines.getLast());
                assertEquals(2, lines.stream().filter(border::equals).count());
                assertThrows(UnsupportedOperationException.class, lines::clear);
            }
        }
        for (String key :
                List.of(
                        "schedule.next-round-soon",
                        "games.Bingo.announcement.introduction",
                        "games.LaserBox.announcement.points")) {
            var saved = doc.get(key);
            for (Object bad :
                    List.of(
                            List.of(),
                            List.of(42),
                            List.of("<accent>━"),
                            List.of("<accent>" + "宽".repeat(30)),
                            List.of("<accent>a\nb"))) {
                doc.set(key, bad);
                assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
            }
            if (key.startsWith("games.")) {
                doc.set(key, List.of("&#ff6b26literal"));
                assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
                doc.set(key, List.of("no highlight"));
                assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
            }
            doc.set(key, saved);
        }
        doc.set("schedule.border", " ");
        assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
    }

    @Test
    void rejectPartialUnknownOrPreformattedRules() throws Exception {
        var doc = document();
        for (Object malformed :
                List.of(
                        List.of(),
                        List.of(" "),
                        List.of(42),
                        List.of("x".repeat(33)),
                        List.of("&c红色"),
                        List.of("a\nb"),
                        "string")) {
            doc.set("games.Bingo.goal", malformed);
            assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
        }
        doc.set("games.Bingo.goal", List.of("有效文本"));
        doc.set("games.Bingo.extra", "bad");
        assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
        doc.set("games.Bingo.extra", null);
        doc.set("games.unknown", true);
        assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
        doc.set("games.unknown", null);
        doc.set("games.SkyBlockle", null);
        assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
    }
}
