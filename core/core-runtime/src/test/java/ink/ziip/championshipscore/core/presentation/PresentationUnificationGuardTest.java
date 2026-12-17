package ink.ziip.championshipscore.core.presentation;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarConfiguration;
import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;
import ink.ziip.championshipscore.shared.presentation.ChatLineWidth;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;

/** Permanent regression guard for unified text, branding, chat width, scoreboards and defaults. */
class PresentationUnificationGuardTest {
    private static final List<String> PRESENTATION =
            List.of(
                    "message.yml",
                    "gui.yml",
                    "scoreboards.yml",
                    "rules.yml",
                    "config.yml",
                    "bingo/lang/zh_CN.yml",
                    "bingo/lang/en_US.yml",
                    "auth-bridge",
                    "auth-proxy");
    private static final Pattern BARE_HEX = Pattern.compile("(?i)#[0-9a-f]{6}");
    private static final Pattern COLOR_TAG =
            Pattern.compile("(?i)<(?:/?#[0-9a-f]{6}|(?:color|gradient|transition):[^<>]+)>");

    private static String readResource(String resource) throws Exception {
        if (resource.startsWith("auth-"))
            return java.nio.file.Files.readString(
                    java.nio.file.Path.of("../../auth", resource, "src/main/resources/config.yml"));
        try (InputStream in =
                PresentationUnificationGuardTest.class.getResourceAsStream("/" + resource)) {
            assertNotNull(in, "Missing resource: " + resource);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static YamlConfiguration yaml(String resource) throws Exception {
        var doc = new YamlConfiguration();
        doc.loadFromString(readResource(resource));
        return doc;
    }

    @Test
    void messageKeysDescribeTheirPurpose() throws Exception {
        var messages = yaml("message.yml");
        assertEquals(
                java.util.Set.of(
                        "dont-edit-this",
                        "palette",
                        "brand",
                        "prefixes",
                        "catalog",
                        "presentation",
                        "server",
                        "admin",
                        "event",
                        "team",
                        "daily",
                        "spectator",
                        "studio",
                        "games",
                        "logs"),
                messages.getKeys(false));
        var numbered = Pattern.compile("[0-9]+(?:\\.|$)");
        var syntax = Pattern.compile("(?:^|\\s)/[a-z][a-z0-9-]*(?:\\s|$)");
        for (String path : messages.getKeys(true)) {
            assertFalse(numbered.matcher(path).find(), path);
            assertFalse(
                    path.matches(".*[.](constructor|on-command|on-click|lambda)([.].*)?"), path);
            if (!messages.isString(path)) continue;
            String text = messages.getString(path);
            if (path.endsWith(".usage") || path.endsWith("-usage"))
                assertTrue(syntax.matcher(text).find(), path);
            if (path.endsWith(".description") || path.endsWith("-description"))
                assertFalse(
                        text.isBlank()
                                || text.stripLeading().startsWith("/")
                                || text.strip().matches("<[^>]+>"),
                        path);
        }
    }

    @Test
    void displayTextUsesThemeTagsAndGuiControlsInheritSharedButtons() throws Exception {
        var legacy = Pattern.compile("(?i)§|&(?:#[0-9a-f]{6}|[0-9a-fk-orx])");
        for (String resource : PRESENTATION) {
            var doc = yaml(resource);
            for (var entry : doc.getValues(true).entrySet()) {
                String path = entry.getKey();
                Object value = entry.getValue();
                if (value instanceof ConfigurationSection) continue;
                String text = String.valueOf(value);
                String location = resource + ":" + path;
                assertFalse(legacy.matcher(text).find(), location);
                if (resource.equals("message.yml")) {
                    if (!path.startsWith("palette.")
                            && !path.equals("brand")
                            && !path.matches("catalog[.]games[.][^.]+[.]color")
                            && !path.matches(
                                    "presentation[.]world-text[.]profiles[.][^.]+[.]background"))
                        assertFalse(BARE_HEX.matcher(text).find(), location);
                } else if (resource.equals("gui.yml") || resource.equals("rules.yml")) {
                    assertFalse(BARE_HEX.matcher(text).find(), location);
                } else {
                    assertFalse(
                            BARE_HEX.matcher(COLOR_TAG.matcher(text).replaceAll("")).find(),
                            location);
                }
                if (resource.equals("gui.yml")
                        && path.endsWith(".title")
                        && !text.isBlank()
                        && !List.of("、", "-").contains(text))
                    assertTrue(
                            RichMessageFormat.rich(text) || text.matches("(%[\\w.-]+%)+"),
                            location + " " + text);
            }
        }
        var gui = yaml("gui.yml");
        for (String key : gui.getKeys(true)) {
            if (key.matches(
                    ".*\\.items\\.(previous|next|page|back|close|refresh|confirm|cancel|border|empty)"))
                assertTrue(gui.isString(key + ".use"), key);
        }
        assertEquals(List.of(), GuiConfig.validate(gui));
        assertFalse(gui.contains("spectator.styles.games"));
    }

    @Test
    void gameSectionsUseCanonicalConfigurationNames() throws Exception {
        var names =
                java.util.Arrays.stream(GameTypeEnum.values())
                        .map(GameTypeEnum::configurationName)
                        .collect(java.util.stream.Collectors.toSet());
        for (String resource :
                List.of("games.yml", "rules.yml", "scoreboards.yml", "message.yml", "gui.yml")) {
            assertTrue(
                    readResource(resource).startsWith("dont-edit-this:\n  version: 2\n"), resource);
            var doc = yaml(resource);
            for (String path : doc.getKeys(true)) {
                if (!doc.isConfigurationSection(path)
                        || !(path.equals("games")
                                || path.endsWith(".games")
                                || path.equals("buttons.daily-record.states")
                                || path.equals("laser.equipment"))) continue;
                var keys =
                        new java.util.HashSet<>(doc.getConfigurationSection(path).getKeys(false));
                if (resource.equals("message.yml")
                        && (path.equals("games") || path.equals("logs.games")))
                    keys.remove("common");
                if (path.equals("map-editor.games")) keys.remove("FourArena");
                if (path.equals("laser.equipment")) keys.removeAll(List.of("guns", "ammo"));
                assertTrue(names.containsAll(keys), resource + ":" + path + " " + keys);
                if (List.of("games.yml", "rules.yml", "scoreboards.yml").contains(resource)
                        || path.equals("catalog.games")
                        || (path.equals("games") && resource.equals("message.yml")))
                    assertEquals(names, keys, resource);
            }
        }
    }

    @Test
    void everyGameHasPureChineseNameEnglishTitleAndCompleteRegistrations() throws Exception {
        YamlConfiguration messages = yaml("message.yml");

        var names =
                java.util.Arrays.stream(GameTypeEnum.values())
                        .map(GameTypeEnum::configurationName)
                        .collect(java.util.stream.Collectors.toSet());
        assertEquals(21, names.size());
        assertEquals(names, messages.getConfigurationSection("catalog.games").getKeys(false));
        for (GameTypeEnum game : GameTypeEnum.values()) {
            String key = "catalog.games." + game.configurationName();
            String zh = messages.getString(key + ".name");
            String en = messages.getString(key + ".english-name");
            assertNotNull(zh, key);
            assertFalse(zh.isBlank() || zh.contains("·"), key);
            assertNotNull(en, key);
            assertFalse(en.isBlank(), key);
            assertTrue(messages.isConfigurationSection("games." + game.configurationName()));
            assertTrue(
                    List.of(
                                    "#31e061", "#ff6b26", "#24abff", "#fff566", "#c070ff",
                                    "#8a70ff", "#ededed", "#ff5555", "#82ddf0", "#5ee7ff")
                            .contains(messages.getString(key + ".color")),
                    key);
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

        YamlConfiguration messages = yaml("message.yml");
        assertTrue(messages.getString("event.vote.player-vote", "").startsWith("<prefix:cc>"));
        assertTrue(messages.getString("presentation.player.chat", "").contains("«%label%<muted>»"));
        assertEquals("<accent>管理员", messages.getString("presentation.player.admin-label"));
        var theme = ink.ziip.championshipscore.shared.presentation.ThemePalette.DEFAULT;
        assertEquals(theme.palette(), messages.getConfigurationSection("palette").getValues(false));
        assertEquals(
                theme.prefixes(), messages.getConfigurationSection("prefixes").getValues(false));
        assertEquals(theme.brand(), messages.getString("brand"));
    }

    @Test
    void bundledTextUsesOnlyMiniMessageAndNoPositionalPlaceholders() throws Exception {
        var legacy = Pattern.compile("(?i)§|&(?:#[0-9a-f]{6}|[0-9a-fk-orx])|\\{[0-9]+}");
        for (String resource : PRESENTATION) {
            String raw = readResource(resource);
            assertFalse(legacy.matcher(raw).find(), resource);
            if (resource.equals("message.yml"))
                assertFalse(Pattern.compile("\\{[\\w.-]+}").matcher(raw).find(), resource);
        }
    }
}
