package ink.ziip.championshipscore.core.config;

import ink.ziip.championshipscore.platform.bukkit.world.generation.WorldBorderConfig;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.shared.config.ConfigUpgrade;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Fold legacy map definitions into the catalog before retiring any source files. */
final class WorldGameMigration {
    private WorldGameMigration() {}

    private static final String BINGO = "games.Bingo.";
    private static final List<String> OPTIONS =
            List.of(
                    "timer",
                    "scatter-radius",
                    "scatter-jitter",
                    "scatter-max-tries",
                    "permanent-effects");

    static void migrate(PluginPaths paths, YamlConfiguration catalog) throws IOException {
        Path folder = paths.bingoDir().resolve("areas");
        for (Path dir = folder; dir != null; dir = dir.getParent())
            if (Files.isSymbolicLink(dir)) throw new IOException("Linked area directory: " + dir);
        var areas = new ArrayList<Path>();
        if (Files.exists(folder)) {
            try (var files = Files.list(folder)) {
                for (var file : files.sorted().toList()) {
                    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                            || !file.getFileName().toString().endsWith(".yml"))
                        throw new IOException("Unexpected legacy area: " + file);
                    areas.add(file);
                }
            }
        }
        if (!catalog.isConfigurationSection("games") && areas.isEmpty()) {
            Files.deleteIfExists(folder);
            return;
        }
        var defaults = PluginLayoutMigrator.bundled("games.yml");
        String original = catalog.saveToString();
        if (!Files.exists(paths.gamesFile())) {
            catalog = PluginLayoutMigrator.bundled("games.yml");
            catalog.set(BINGO + "presets", null);
            catalog.set(BINGO + "world", null);
        }
        var custom = new HashMap<String, Integer>();
        for (Path file : areas) importArea(catalog, defaults, custom, file);
        for (String game : List.of("Bingo", "MineHunt")) {
            String root = "games." + game + ".";
            for (var key : WorldBorderConfig.KEYS) {
                String dim = key.substring(0, key.indexOf('.'));
                String old =
                        root + "rules." + (key.endsWith(".border") ? "border." : "pregen.") + dim;
                String target = root + "world." + key;
                Object fallback = game.equals("Bingo") ? custom.get(key) : null;
                Object legacy = catalog.get(old, fallback);
                if (legacy != null
                        && (!catalog.contains(target)
                                || Objects.equals(catalog.get(target), defaults.get(target)))) {
                    catalog.set(target, legacy);
                }
            }
            for (var key : List.of("border", "pregen", "execution-mode", "locale", "prefix"))
                catalog.set(root + "rules." + key, null);
            PluginLayoutMigrator.merge(catalog, defaults, root + "world");
        }
        PluginLayoutMigrator.merge(catalog, defaults, BINGO + "presets");
        PluginLayoutMigrator.merge(catalog, defaults, "games.MineHunt");
        PluginLayoutMigrator.merge(catalog, defaults, "games.FrostHunter");
        var next = catalog.saveToString();
        if (!original.equals(next) || !areas.isEmpty()) {
            try {
                GamesConfig.parse(catalog);
            } catch (IllegalArgumentException error) {
                throw new IOException("Invalid migrated world game catalog", error);
            }
            Files.createDirectories(paths.gamesFile().getParent());
            if (!original.equals(next)) ConfigUpgrade.replace(paths.gamesFile(), next);
        }
        for (Path file : areas) Files.delete(file);
        Files.deleteIfExists(folder);
    }

    private static void importArea(
            YamlConfiguration catalog,
            YamlConfiguration defaults,
            Map<String, Integer> custom,
            Path file)
            throws IOException {
        var area = new YamlConfiguration();
        try {
            area.load(file.toFile());
        } catch (InvalidConfigurationException e) {
            throw new IOException("Invalid legacy area " + file, e);
        }
        if (area.contains(ConfigUpgrade.VERSION))
            ConfigUpgrade.requireVersion(area.get(ConfigUpgrade.VERSION), 2);
        String name = file.getFileName().toString();
        String id = name.substring(0, name.length() - 4);
        if (id.isBlank() || id.contains(".")) throw new IOException("Invalid preset name: " + name);
        String preset = BINGO + "presets." + id + ".";
        for (String key : OPTIONS) {
            var fallback =
                    key.equals("timer")
                            ? catalog.get(BINGO + "rules.default-timer", 900)
                            : defaults.get(BINGO + "presets.bingo." + key);
            var value = area.get(key, fallback);
            if (!catalog.contains(preset + key)
                    || Objects.equals(catalog.get(preset + key), defaults.get(preset + key)))
                catalog.set(preset + key, value);
            else if (!Objects.equals(catalog.get(preset + key), value))
                throw new IOException("Conflicting Bingo preset " + id + " option " + key);
        }
        var baseline = WorldBorderConfig.values(WorldBorderSpec.defaults(GameType.BINGO));
        for (int i = 0; i < baseline.size(); i++) {
            String key = WorldBorderConfig.KEYS.get(i);
            var value = area.get("worlds." + key.replace(".border", ".diameter"));
            if (value == null || baseline.get(i).equals(value)) continue;
            if (!(value instanceof Integer n))
                throw new IOException("Invalid dimension setting: " + file);
            var prev = custom.putIfAbsent(key, n);
            if (prev != null && !prev.equals(n))
                throw new IOException("Conflicting area dimensions for " + key);
        }
    }
}
