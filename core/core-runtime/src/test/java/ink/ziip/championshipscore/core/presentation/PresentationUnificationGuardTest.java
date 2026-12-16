package ink.ziip.championshipscore.core.presentation;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarConfiguration;
import ink.ziip.championshipscore.shared.presentation.ChatLineWidth;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Permanent regression guard for unified text, branding, chat width, scoreboards and defaults. */
class PresentationUnificationGuardTest {
    private static final Pattern BARE_HEX = Pattern.compile("(?i)(^|[^&<:])#[0-9a-f]{6}");

    private static String readResource(String resource) throws Exception {
        try (InputStream in =
                PresentationUnificationGuardTest.class.getResourceAsStream("/" + resource)) {
            assertNotNull(in, "Missing resource: " + resource);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static YamlConfiguration yaml(String resource) throws Exception {
        try (InputStream in =
                PresentationUnificationGuardTest.class.getResourceAsStream("/" + resource)) {
            assertNotNull(in, "Missing resource: " + resource);
            YamlConfiguration doc = new YamlConfiguration();
            doc.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            return doc;
        }
    }

    @Test
    void yamlResourcesContainNoSectionSignsOrBareHexColors() throws Exception {
        for (String resource :
                List.of(
                        "message.yml",
                        "scoreboards.yml",
                        "rules.yml",
                        "bingo/lang/zh_CN.yml",
                        "bingo/lang/en_US.yml")) {
            YamlConfiguration doc = yaml(resource);
            for (Map.Entry<String, Object> entry : doc.getValues(true).entrySet()) {
                String path = entry.getKey();
                if (path.endsWith(".background")) continue;
                Object value = entry.getValue();
                if (value instanceof String text) {
                    assertFalse(text.contains("§"), resource + ":" + path + " contains §");
                    assertFalse(
                            BARE_HEX.matcher(text).find(),
                            resource + ":" + path + " contains bare hex: " + text);
                } else if (value instanceof List<?> list) {
                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i) instanceof String text) {
                            assertFalse(
                                    text.contains("§"),
                                    resource + ":" + path + "[" + i + "] contains §");
                            assertFalse(
                                    BARE_HEX.matcher(text).find(),
                                    resource
                                            + ":"
                                            + path
                                            + "["
                                            + i
                                            + "] contains bare hex: "
                                            + text);
                        }
                    }
                }
            }
        }
    }

    @Test
    void everyGameHasPureChineseNameEnglishTitleAndCompleteRegistrations() throws Exception {
        YamlConfiguration messages = yaml("message.yml");
        YamlConfiguration gui = yaml("gui.yml");
        ConfigurationSection spectatorGames = gui.getConfigurationSection("spectator.styles.games");
        assertNotNull(spectatorGames);

        for (GameTypeEnum game : GameTypeEnum.values()) {
            String key =
                    switch (game) {
                        case RiptideRush -> "riptiderush";
                        case FrostbiteFrenzy -> "frostbite-showdown";
                        case FrostbiteConquest -> "frostbite-conquest";
                        default -> game.commandName();
                    };
            String zh = messages.getString("game." + key);
            String en = messages.getString("game-en." + key);
            assertNotNull(zh, "Missing game." + key);
            assertFalse(zh.isBlank(), "Blank game." + key);
            assertFalse(zh.contains("·"), "Bilingual leak in game." + key + ": " + zh);
            assertNotNull(en, "Missing game-en." + key);
            assertFalse(en.isBlank(), "Blank game-en." + key);
            assertTrue(
                    spectatorGames.isConfigurationSection(game.commandName()),
                    "Missing gui.yml spectator.styles.games." + game.commandName());
        }
    }

    @Test
    void rulesAndScheduleMessagesStayWithinSingleLineChatWidth() throws Exception {
        YamlConfiguration rules = yaml("rules.yml");
        for (GameTypeEnum game : GameTypeEnum.values()) {
            ConfigurationSection section =
                    rules.getConfigurationSection("games." + game.configurationName());
            assertNotNull(section, "Missing rules.yml section " + game.commandName());
            for (String key : List.of("goal", "play", "score", "tips")) {
                List<String> lines = section.getStringList(key);
                assertFalse(lines.isEmpty(), game.commandName() + "." + key);
                for (String line : lines) {
                    int width = ChatLineWidth.estimatePixels("• " + line);
                    assertTrue(
                            width <= ChatLineWidth.SAFE_SINGLE_LINE_PIXELS,
                            game.commandName() + "." + key + " wraps (" + width + "px): " + line);
                }
            }
        }

        assertTrue(
                ChatLineWidth.estimatePixels(rules.getString("schedule.border"))
                        <= ChatLineWidth.SAFE_SINGLE_LINE_PIXELS);
        var schedule =
                ink.ziip.championshipscore.core.config.manager.GameIntroductions.parse(rules);
        for (var game : GameTypeEnum.values()) {
            for (var lines :
                    List.of(schedule.scheduleIntroduction(game), schedule.schedulePoints(game))) {
                assertTrue(lines.stream().anyMatch(l -> l.contains("<accent>")), game.name());
                for (String line : lines.subList(1, lines.size() - 1)) {
                    assertFalse(line.contains("━"));
                    assertTrue(
                            ChatLineWidth.estimatePixels(line)
                                    <= ChatLineWidth.SAFE_SINGLE_LINE_PIXELS,
                            line);
                }
            }
        }
        assertTrue(schedule.scheduleIntroduction(GameTypeEnum.FrostbiteConquest).size() >= 4);
    }

    @Test
    void brandingUsesBrightOrangeGradientAndSidebarsAreUniform() throws Exception {
        var url = PresentationUnificationGuardTest.class.getResource("/scoreboards.yml");
        assertNotNull(url);
        var bundled = yaml("scoreboards.yml");
        assertEquals(2, bundled.get("dont-edit-this.version"));
        assertTrue(bundled.getBoolean("settings.papi-fallback"));
        assertFalse(Pattern.compile("%[^%\\s]+%").matcher(readResource("scoreboards.yml")).find());
        assertEquals(
                GameTypeEnum.values().length,
                bundled.getConfigurationSection("boards.games").getKeys(false).size());
        SidebarConfiguration config = SidebarConfiguration.load(new File(url.toURI()));
        assertTrue(config.lobby().title().contains("联") && config.lobby().title().contains("赛"));
        assertTrue(config.lobby().title().contains("<gradient:#ffb830:#ff580e>"));
        assertTrue(
                config.lobby().lines().stream()
                        .anyMatch(line -> line.contains("{lobby.round-max}")));

        String topSeparator = config.lobby().lines().getFirst();
        for (GameTypeEnum game : GameTypeEnum.values()) {
            var template = config.game(game).base();
            assertEquals(config.lobby().title(), template.title(), game.name());
            assertEquals(
                    topSeparator,
                    template.lines().getFirst(),
                    "Sidebar missing top separator in " + game.name());
            assertTrue(
                    template.lines().stream().anyMatch(l -> l.contains("{game.name}")),
                    game.name());
            assertTrue(
                    template.lines().stream().anyMatch(l -> l.contains("{game.status}")),
                    game.name());
            assertEquals(config.lobby().lines().getLast(), template.lines().getLast(), game.name());
            assertTrue(
                    template.lines().stream().filter(String::isEmpty).count() >= 2,
                    "Sidebar missing blank-line section separation in " + game.name());
            assertFalse(
                    template.lines().stream()
                            .anyMatch(
                                    l ->
                                            l.contains("轮")
                                                    && (l.contains("/9")
                                                            || l.contains("/6")
                                                            || l.contains("/3"))),
                    "Hardcoded round denominator in " + game.name());
            // Ranking sidebars must never overflow 15 lines when 16 teams compete and viewer is
            // 16th.
            if (template.lines().contains("{ranking}")) {
                int maxRows = Math.max(1, Math.min(8, 16 - template.lines().size()));
                var ranked = java.util.stream.IntStream.rangeClosed(1, 16).boxed().toList();
                var visible =
                        ink.ziip.championshipscore.shared.presentation.RankingWindow.selectBounded(
                                ranked, 16, maxRows);
                assertTrue(
                        visible.size() <= maxRows, game.name() + " ranking rows exceeded maxRows");
                assertTrue(visible.contains(16), game.name() + " dropped viewer row");
                assertTrue(
                        template.lines().size() - 1 + visible.size() <= 15,
                        game.name() + " sidebar overflows 15 lines and clips footer");
            }
        }
        assertEquals(topSeparator, config.mapStatus().lines().getFirst());
        assertEquals(topSeparator, config.mapEdit().lines().getFirst());

        var pwLines = String.join("\n", config.game(GameTypeEnum.ParkourWarrior).base().lines());
        for (var key :
                List.of(
                        "main-total",
                        "star2",
                        "star3",
                        "star4",
                        "star5",
                        "sub1",
                        "sub2",
                        "sub3",
                        "sub4")) assertTrue(pwLines.contains("{parkourwarrior." + key + "}"), key);
        var raceLines = String.join("\n", config.game(GameTypeEnum.AceRace).base().lines());
        for (var key : List.of("position", "lap", "checkpoint", "lap-times", "finished"))
            assertTrue(raceLines.contains("{acerace." + key + "}"), key);

        // Verify zero legacy &0-&f color codes in primary player-facing resources.
        var legacyColor = java.util.regex.Pattern.compile("(?i)[§]|&(?:#|[0-9a-fklmnorx])");
        for (String resource :
                List.of(
                        "scoreboards.yml",
                        "rules.yml",
                        "config.yml",
                        "bingo/lang/zh_CN.yml",
                        "bingo/lang/en_US.yml")) {
            String raw = readResource(resource);
            assertFalse(
                    legacyColor.matcher(raw).find(),
                    "Legacy &color code still present in " + resource);
        }

        YamlConfiguration messages = yaml("message.yml");
        assertTrue(messages.getString("vote.player-vote", "").contains("&#ffb028&lC&#ff6b18&lC"));
        assertTrue(
                messages.getString("presentation.player.chat", "").contains("«%label%&#bababa»"));
        assertEquals("&#ff6b26管理员", messages.getString("presentation.player.admin-label"));
    }
}
