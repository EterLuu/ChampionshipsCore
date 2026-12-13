package ink.ziip.championshipscore.presentation;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.presentation.sidebar.SidebarConfiguration;
import ink.ziip.championshipscore.shared.presentation.ChatLineWidth;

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
    private static final Pattern BARE_HEX = Pattern.compile("(?i)(^|[^&])#[0-9a-f]{6}");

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
                        "schedule-message.yml",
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
            ConfigurationSection section = rules.getConfigurationSection(game.commandName());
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

        YamlConfiguration schedule = yaml("schedule-message.yml");
        for (String key : schedule.getKeys(false)) {
            if ("dont-edit-this".equals(key)) continue;
            List<String> lines = schedule.getStringList(key);
            assertFalse(lines.isEmpty(), "Empty schedule-message entry: " + key);
            if (!"next-round-soon".equals(key)) {
                assertTrue(
                        lines.stream().anyMatch(l -> l.contains("&#ff6b26")),
                        "Missing orange highlight (&#ff6b26) in schedule-message." + key);
            }
            for (String line : lines) {
                int width = ChatLineWidth.estimatePixels(line);
                assertTrue(
                        width <= ChatLineWidth.SAFE_SINGLE_LINE_PIXELS,
                        "schedule-message." + key + " wraps (" + width + "px): " + line);
            }
        }
        assertFalse(schedule.getStringList("dodgebolt").isEmpty());
        assertFalse(schedule.getStringList("sulfur-soccer").isEmpty());
        assertTrue(schedule.getStringList("frostbite-conquest").size() >= 4);
    }

    @Test
    void brandingUsesBrightOrangeGradientAndSidebarsAreUniform() throws Exception {
        var url = PresentationUnificationGuardTest.class.getResource("/scoreboards.yml");
        assertNotNull(url);
        SidebarConfiguration config = SidebarConfiguration.load(new File(url.toURI()));
        assertTrue(config.lobby().title().contains("联") && config.lobby().title().contains("赛"));
        assertTrue(config.lobby().title().contains("&#ffb830"));
        assertTrue(
                config.lobby().lines().stream()
                        .anyMatch(line -> line.contains("%schedule_round_max%")));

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

        // Verify ParkourWarrior sidebar uses real ParkourWarriorPlaceholder keys.
        var pwLines = String.join("\n", config.game(GameTypeEnum.ParkourWarrior).base().lines());
        assertTrue(pwLines.contains("%parkourwarrior_player_total_main_checkpoints_[areaName]%"));
        assertTrue(
                pwLines.contains(
                        "%parkourwarrior_player_progress_sub_checkpoint_[areaName]_sub1%"));
        assertTrue(pwLines.contains("%parkourwarrior_player_main_checkpoints_[areaName]%"));
        assertTrue(pwLines.contains("%parkourwarrior_player_3rd_checkpoints_[areaName]%"));
        assertTrue(pwLines.contains("%parkourwarrior_player_4th_checkpoints_[areaName]%"));
        assertTrue(pwLines.contains("%parkourwarrior_player_5th_checkpoints_[areaName]%"));

        // Verify zero legacy &0-&f color codes in primary player-facing resources.
        var legacyColor = java.util.regex.Pattern.compile("&[0-9a-fA-F]");
        for (String resource :
                List.of(
                        "scoreboards.yml",
                        "schedule-message.yml",
                        "message.yml",
                        "bingo/lang/zh_CN.yml")) {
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

    @Test
    void frostbiteDefaultTemplatesUseAdventureIntroductionMode() throws Exception {
        for (String resource :
                List.of("frostbite-conquest/area.yml", "frostbite-showdown/area.yml")) {
            YamlConfiguration area = yaml(resource);
            assertEquals("ADVENTURE", area.getString("introduction-game-mode"), resource);
        }
    }
}
