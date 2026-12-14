package ink.ziip.championshipscore.core.config.manager;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.message.GameMessages;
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
            "&#fff566&l%game% &#bababa•&#ededed %title% &#bababa%index%/%total%";
    private static final String DEFAULT_LINE = "&#ff6b26• &#ededed%line%";
    private final List<String> titles;
    private static final Pattern FORMATTING =
            Pattern.compile("(?i)[§\\p{Cntrl}]|&[0-9a-fklmnorx#]|#[a-f0-9]{6}|[━═]|==");
    private final Map<GameTypeEnum, List<List<String>>> entries;

    private GameIntroductions(Map<GameTypeEnum, List<List<String>>> entries, List<String> titles) {
        this.titles = List.copyOf(titles);
        this.entries = Map.copyOf(entries);
    }

    static GameIntroductions load(RuntimePlugin plugin)
            throws IOException, InvalidConfigurationException {
        var path = plugin.paths().rulesFile();
        BaseConfigurationFile.seedResource(plugin, "rules.yml", path);
        var yaml = new YamlConfiguration();
        yaml.load(path.toFile());
        return parse(yaml);
    }

    static GameIntroductions parse(YamlConfiguration yaml) {
        var entries = new EnumMap<GameTypeEnum, List<List<String>>>(GameTypeEnum.class);
        var unknown = new LinkedHashSet<>(yaml.getKeys(false));
        var header = yaml.getConfigurationSection("titles");
        unknown.remove("titles");
        if (unknown.remove("dont-edit-this"))
            BaseConfigurationFile.validateVersion(
                    yaml.getInt("dont-edit-this.version", -1), 1, "config/rules.yml");
        if (header == null || !header.getKeys(false).equals(Set.copyOf(KEYS)))
            throw new IllegalArgumentException("titles requires " + KEYS);
        var titles = KEYS.stream().map(key -> plain(header.get(key), "titles." + key, 10)).toList();
        for (var game : GameTypeEnum.values()) {
            String token = game.commandName();
            unknown.remove(token);
            var section = yaml.getConfigurationSection(token);
            if (section == null || !section.getKeys(false).equals(Set.copyOf(KEYS)))
                throw new IllegalArgumentException(token + " requires " + KEYS);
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
        return new GameIntroductions(entries, titles);
    }

    private static String plain(Object value, String path, int limit) {
        if (!(value instanceof String text)
                || text.isBlank()
                || !text.equals(text.strip())
                || text.codePointCount(0, text.length()) > limit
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
