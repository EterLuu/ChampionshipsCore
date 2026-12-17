package ink.ziip.championshipscore.core.config.manager;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;
import ink.ziip.championshipscore.shared.presentation.ChatLineWidth;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

/** One validated snapshot per reload. Every map and the remote manifest use these same sections. */
public final class GameIntroductions {
    private static final List<String> KEYS = List.of("goal", "play", "score", "tips");
    private static final String DEFAULT_HEADER =
            "<highlight><bold>%game% </bold><muted>•<primary> %title% <muted>%index%/%total%";
    private static final String DEFAULT_LINE = "<accent>• <primary>%line%";
    private final List<String> titles;
    private static final Pattern FORMATTING =
            Pattern.compile("(?i)[§\\p{Cntrl}]|&[0-9a-fklmnorx#]|#[a-f0-9]{6}|[━═]|==");
    private final Map<GameTypeEnum, List<List<String>>> entries;

    private final Map<GameTypeEnum, List<String>> introductions;
    private final Map<GameTypeEnum, List<String>> points;
    private final List<String> nextRoundSoon;
    private final Pacing pacing;
    private final VotingSettings voting;

    public record VotingSettings(int durationSeconds, int blindFinalSeconds) {
        public static final VotingSettings DEFAULT = new VotingSettings(90, 15);

        static VotingSettings parse(YamlConfiguration yaml) {
            return new VotingSettings(
                    yaml.get("voting.duration-seconds") instanceof Integer duration && duration >= 5
                            ? duration
                            : DEFAULT.durationSeconds,
                    yaml.get("voting.blind-final-seconds") instanceof Integer blind && blind >= 0
                            ? blind
                            : DEFAULT.blindFinalSeconds);
        }
    }

    public VotingSettings voting() {
        return voting;
    }

    public record Pacing(
            int openingCountdownSeconds,
            int interRoundCountdownSeconds,
            int arenaPreparationSeconds) {
        public static final Pacing DEFAULT = new Pacing(10, 5, 12);

        private static int seconds(YamlConfiguration yaml, String key, int fallback, int minimum) {
            String path = "schedule." + key;
            if (!yaml.contains(path)) return fallback;
            if (!(yaml.get(path) instanceof Integer value)
                    || value < minimum
                    || value > Integer.MAX_VALUE - 5)
                throw new IllegalArgumentException("Invalid duration for " + path);
            return value;
        }

        static Pacing parse(YamlConfiguration yaml) {
            return new Pacing(
                    seconds(yaml, "opening-countdown-seconds", DEFAULT.openingCountdownSeconds, 1),
                    seconds(
                            yaml,
                            "inter-round-countdown-seconds",
                            DEFAULT.interRoundCountdownSeconds,
                            1),
                    seconds(yaml, "arena-preparation-seconds", DEFAULT.arenaPreparationSeconds, 0));
        }
    }

    public static Pacing pacing(RuntimePlugin plugin) {
        var configuration = plugin.getConfigurationManager();
        return configuration == null ? Pacing.DEFAULT : configuration.introductions().pacing();
    }

    public Pacing pacing() {
        return pacing;
    }

    private GameIntroductions(
            Map<GameTypeEnum, List<List<String>>> entries,
            List<String> titles,
            Map<GameTypeEnum, List<String>> introductions,
            Map<GameTypeEnum, List<String>> points,
            List<String> nextRoundSoon,
            Pacing pacing,
            VotingSettings voting) {
        this.voting = voting;
        this.pacing = pacing;
        this.titles = List.copyOf(titles);
        this.entries = Map.copyOf(entries);
        this.introductions = Map.copyOf(introductions);
        this.points = Map.copyOf(points);
        this.nextRoundSoon = nextRoundSoon;
    }

    public List<String> scheduleIntroduction(GameTypeEnum game) {
        return introductions.get(game);
    }

    public List<String> schedulePoints(GameTypeEnum game) {
        return points.get(game);
    }

    public List<String> nextRoundSoon() {
        return nextRoundSoon;
    }

    static GameIntroductions load(RuntimePlugin plugin)
            throws IOException, InvalidConfigurationException {
        var path = plugin.paths().rulesFile();
        BaseConfigurationFile.seedResource(plugin, "rules.yml", path);
        var yaml = new YamlConfiguration();
        yaml.load(path.toFile());
        return parse(yaml);
    }

    public static GameIntroductions parse(YamlConfiguration yaml) {
        if (!Integer.valueOf(2).equals(yaml.get("dont-edit-this.version"))
                || !yaml.getKeys(false).containsAll(Set.of("titles", "schedule", "games"))
                || !Set.of("dont-edit-this", "titles", "schedule", "games", "voting")
                        .containsAll(yaml.getKeys(false)))
            throw new IllegalArgumentException(
                    "Expected rules.yml version 2 with titles, schedule and games");
        var schedule = yaml.getConfigurationSection("schedule");
        if (schedule == null
                || !Set.of(
                                "border",
                                "next-round-soon",
                                "opening-countdown-seconds",
                                "inter-round-countdown-seconds",
                                "arena-preparation-seconds")
                        .containsAll(schedule.getKeys(false))
                || !(schedule.get("border") instanceof String border)
                || border.isBlank()
                || border.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException(
                    "Invalid schedule.border or schedule.next-round-soon");
        var next = framed(yaml, "schedule.next-round-soon", border, false);
        var entries = new EnumMap<GameTypeEnum, List<List<String>>>(GameTypeEnum.class);
        var introductions = new EnumMap<GameTypeEnum, List<String>>(GameTypeEnum.class);
        var points = new EnumMap<GameTypeEnum, List<String>>(GameTypeEnum.class);
        var games = yaml.getConfigurationSection("games");
        if (games == null) throw new IllegalArgumentException("Missing games");
        var unknown = new LinkedHashSet<>(games.getKeys(false));
        var header = yaml.getConfigurationSection("titles");
        if (header == null || !header.getKeys(false).equals(Set.copyOf(KEYS)))
            throw new IllegalArgumentException("titles requires " + KEYS);
        var titles = KEYS.stream().map(key -> plain(header.get(key), "titles." + key, 10)).toList();
        for (var game : GameTypeEnum.values()) {
            String token = game.configurationName();
            unknown.remove(token);
            var section = games.getConfigurationSection(token);
            if (section == null
                    || !section.getKeys(false)
                            .equals(Set.of("goal", "play", "score", "tips", "announcement")))
                throw new IllegalArgumentException(
                        token + " requires " + KEYS + " and announcement");
            var announcement = section.getConfigurationSection("announcement");
            if (announcement == null
                    || !announcement.getKeys(false).equals(Set.of("introduction", "points")))
                throw new IllegalArgumentException(token + " requires introduction and points");
            String path = "games." + token + ".announcement.";
            introductions.put(game, framed(yaml, path + "introduction", border, true));
            points.put(game, framed(yaml, path + "points", border, true));
            var pages = new ArrayList<List<String>>();
            for (String key : KEYS) {
                var lines = section.getList(key);
                if (lines == null || lines.isEmpty() || lines.size() > 4)
                    throw new IllegalArgumentException(token + "." + key + " requires 1-4 lines");
                var page = new ArrayList<String>();
                for (Object item : lines) {
                    String line = plain(item, token + "." + key + " line " + (page.size() + 1), 30);
                    if (ChatLineWidth.estimatePixels("• " + line)
                            > ChatLineWidth.SAFE_SINGLE_LINE_PIXELS) {
                        throw new IllegalArgumentException(
                                token
                                        + "."
                                        + key
                                        + " line "
                                        + (page.size() + 1)
                                        + " exceeds single-line chat width ("
                                        + ChatLineWidth.estimatePixels("• " + line)
                                        + "px)");
                    }
                    page.add(line);
                }
                pages.add(List.copyOf(page));
            }
            entries.put(game, List.copyOf(pages));
        }
        if (!unknown.isEmpty()) throw new IllegalArgumentException("Unknown games " + unknown);
        return new GameIntroductions(
                entries,
                titles,
                introductions,
                points,
                next,
                Pacing.parse(yaml),
                VotingSettings.parse(yaml));
    }

    private static List<String> framed(
            YamlConfiguration yaml, String path, String border, boolean requireHighlight) {
        var raw = yaml.getList(path);
        if (raw == null || raw.isEmpty())
            throw new IllegalArgumentException("Missing lines for " + path);
        var lines = new ArrayList<String>();
        lines.add(border);
        boolean highlighted = false;
        for (var item : raw) {
            if (!(item instanceof String line)
                    || line.contains("━")
                    || line.contains("═")
                    || line.codePoints().anyMatch(Character::isISOControl)
                    || !ChatLineWidth.fitsSingleLine(RichMessageFormat.component(line)))
                throw new IllegalArgumentException(
                        "Invalid single chat line in " + path + " at " + lines.size());
            highlighted |= line.toLowerCase(Locale.ROOT).contains("<accent>");
            lines.add(line);
        }
        if (requireHighlight && !highlighted)
            throw new IllegalArgumentException("Missing <accent> in " + path);
        lines.add(border);
        return List.copyOf(lines);
    }

    private static String plain(Object value, String path, int limit) {
        if (!(value instanceof String text)
                || text.isBlank()
                || !text.equals(text.strip())
                || text.codePointCount(0, text.length()) > limit
                || RichMessageFormat.rich(text)
                || FORMATTING.matcher(text).find())
            throw new IllegalArgumentException(
                    path + " requires 1-" + limit + " plain text characters");
        return text;
    }

    public List<List<String>> sections(GameTypeEnum game) {
        String headerTemplate =
                GameMessages.GAME_INTRODUCTION_SECTION_HEADER != null
                                && !GameMessages.GAME_INTRODUCTION_SECTION_HEADER.isBlank()
                        ? GameMessages.GAME_INTRODUCTION_SECTION_HEADER
                        : DEFAULT_HEADER;
        String lineTemplate =
                GameMessages.GAME_INTRODUCTION_SECTION_LINE != null
                                && !GameMessages.GAME_INTRODUCTION_SECTION_LINE.isBlank()
                        ? GameMessages.GAME_INTRODUCTION_SECTION_LINE
                        : DEFAULT_LINE;
        var pages = new ArrayList<List<String>>();
        var body = entries.get(game);
        for (int i = 0; i < body.size(); i++) {
            var lines = new ArrayList<String>();
            lines.add(
                    headerTemplate
                            .replace("%game%", game.toString())
                            .replace("%title%", titles.get(i))
                            .replace("%index%", Integer.toString(i + 1))
                            .replace("%total%", Integer.toString(body.size())));
            for (String item : body.get(i)) {
                lines.add(lineTemplate.replace("%line%", item));
            }
            pages.add(List.copyOf(lines));
        }
        return List.copyOf(pages);
    }
}
