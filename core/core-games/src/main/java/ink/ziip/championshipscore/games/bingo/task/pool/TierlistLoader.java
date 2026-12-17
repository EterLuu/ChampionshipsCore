package ink.ziip.championshipscore.games.bingo.task.pool;

import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.logging.LogText;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Reads optional tier lists from {@code <dataFolder>/games/bingo/tierlists/*.yml}. The active list
 * name is supplied by the caller (blank = none). A list re-ranks objectives by id without touching
 * the catalog.
 */
public final class TierlistLoader {
    private static final String DIR = "tierlists";
    private static final String RESOURCE_DIR = "bingo/tierlists";
    private static final String[] BUNDLED = {"default"};

    private TierlistLoader() {}

    /** Loads the named tier list, or {@link Tierlist#EMPTY} when blank/missing. */
    public static Tierlist load(JavaPlugin plugin, String selected) {
        ensureBundled(plugin);
        if (selected == null || selected.isBlank()) {
            return Tierlist.EMPTY;
        }
        String name = normalizeName(selected);
        File file = new File(dir(plugin), name + ".yml");
        if (!file.exists()) {
            plugin.getLogger()
                    .warning(
                            gameLog(
                                    MessageConfig.logText("logs.games.Bingo.tiers.tag"),
                                    MessageConfig.logText(
                                            "logs.games.Bingo.tiers.inline-fallback", name)));
            return Tierlist.EMPTY;
        }
        try {
            Tierlist tierlist =
                    parse(
                            YamlConfiguration.loadConfiguration(file),
                            plugin.getLogger(),
                            name + ".yml");
            plugin.getLogger()
                    .info(
                            gameLog(
                                    MessageConfig.logText("logs.games.Bingo.tiers.tag"),
                                    MessageConfig.logText(
                                            "logs.games.Bingo.tiers.loaded",
                                            name,
                                            (tierlist.isEmpty()
                                                    ? MessageConfig.logText(
                                                            "logs.games.Bingo.tiers.no-valid-rules")
                                                    : ""))));
            return tierlist;
        } catch (Exception e) {
            plugin.getLogger()
                    .warning(
                            gameLog(
                                    MessageConfig.logText("logs.games.Bingo.tiers.tag"),
                                    MessageConfig.logText(
                                            "logs.games.Bingo.tiers.parse-failed",
                                            name,
                                            e.getMessage())));
            return Tierlist.EMPTY;
        }
    }

    private static Tierlist parse(YamlConfiguration y, Logger log, String sourceName) {
        ConfigurationSection tiers = y.getConfigurationSection("tiers");
        if (tiers == null) {
            log.warning(
                    gameLog(
                            MessageConfig.logText("logs.games.Bingo.tiers.tag"),
                            MessageConfig.logText(
                                    "logs.games.Bingo.tiers.missing-section", sourceName)));
            return Tierlist.EMPTY;
        }
        Map<Difficulty, List<String>> map = new EnumMap<>(Difficulty.class);
        for (String key : tiers.getKeys(false)) {
            Difficulty tier = Tierlist.parseTier(key);
            if (tier == null) {
                log.warning(
                        gameLog(
                                MessageConfig.logText("logs.games.Bingo.tiers.tag"),
                                MessageConfig.logText(
                                        "logs.games.Bingo.tiers.invalid-difficulty",
                                        sourceName,
                                        key)));
                continue;
            }
            List<String> tokens = new ArrayList<>(tiers.getStringList(key));
            map.computeIfAbsent(tier, k -> new ArrayList<>()).addAll(tokens);
        }
        return Tierlist.of(map);
    }

    private static void ensureBundled(JavaPlugin plugin) {
        File dir = dir(plugin);
        if (!dir.exists() && !dir.mkdirs()) {
            plugin.getLogger()
                    .warning(
                            gameLog(
                                    MessageConfig.logText("logs.games.Bingo.tiers.tag"),
                                    MessageConfig.logText(
                                            "logs.games.Bingo.tiers.directory-failed",
                                            dir.getPath())));
            return;
        }
        for (String name : BUNDLED) {
            File file = new File(dir, name + ".yml");
            if (file.exists()) continue;
            try (InputStream in = plugin.getResource(RESOURCE_DIR + "/" + name + ".yml")) {
                if (in == null) continue;
                Files.copy(in, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                plugin.getLogger()
                        .info(
                                gameLog(
                                        MessageConfig.logText("logs.games.Bingo.tiers.tag"),
                                        MessageConfig.logText(
                                                "logs.games.Bingo.tiers.generated", name)));
            } catch (IOException e) {
                plugin.getLogger()
                        .warning(
                                gameLog(
                                        MessageConfig.logText("logs.games.Bingo.tiers.tag"),
                                        MessageConfig.logText(
                                                "logs.games.Bingo.tiers.export-failed",
                                                name,
                                                e.getMessage())));
            }
        }
    }

    private static File dir(JavaPlugin plugin) {
        return PluginPaths.of(plugin.getDataFolder().toPath()).bingoDir().resolve(DIR).toFile();
    }

    private static String normalizeName(String name) {
        String trimmed = name.trim();
        if (trimmed.toLowerCase(Locale.ROOT).endsWith(".yml")) {
            trimmed = trimmed.substring(0, trimmed.length() - ".yml".length());
        }
        return trimmed.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    private static String gameLog(String event, String message) {
        return LogText.formatModuleLog("Bingo", event, message);
    }
}
