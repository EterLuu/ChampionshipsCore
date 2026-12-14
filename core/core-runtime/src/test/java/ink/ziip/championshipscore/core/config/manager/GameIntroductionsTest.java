package ink.ziip.championshipscore.core.config.manager;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

class GameIntroductionsTest {
    private static YamlConfiguration document() throws Exception {
        var yaml = new YamlConfiguration();
        try (var in = GameIntroductionsTest.class.getResourceAsStream("/rules.yml")) {
            yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return yaml;
    }

    @Test
    void versionHeaderIsOptionalButValidated() throws Exception {
        var yaml = document();
        assertEquals(1, yaml.getInt("dont-edit-this.version"));
        yaml.set("dont-edit-this.version", 2);
        assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(yaml));
        yaml.set("dont-edit-this", null);
        assertDoesNotThrow(() -> GameIntroductions.parse(yaml));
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
                                .translateColorCodes("&#ff6b26• &#ededed");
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
        doc.set("skywars.goal", List.of("新版介绍"));
        assertFalse(rules.sections(GameTypeEnum.SkyWars).toString().contains("新版介绍"));
        assertFalse(rules.sections(GameTypeEnum.SkyWars).toString().contains("乐魂"));
        assertTrue(rules.sections(GameTypeEnum.SkyBlockle).toString().contains("乐魂"));
        assertThrows(
                UnsupportedOperationException.class,
                () -> rules.sections(GameTypeEnum.Bingo).getFirst().clear());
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
            doc.set("bingo.goal", malformed);
            assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
        }
        doc.set("bingo.goal", List.of("有效文本"));
        doc.set("bingo.extra", "bad");
        assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
        doc.set("bingo.extra", null);
        doc.set("unknown", true);
        assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
        doc.set("unknown", null);
        doc.set("skyblockle", null);
        assertThrows(IllegalArgumentException.class, () -> GameIntroductions.parse(doc));
    }
}
