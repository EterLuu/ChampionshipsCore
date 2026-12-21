package ink.ziip.championshipscore.worker.config;

import ink.ziip.championshipscore.platform.bukkit.world.generation.WorldBorderConfig;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.shared.config.ConfigUpgrade;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Reads retired v2 layouts before the worker loads its canonical settings. */
final class WorkerConfigMigration {
    private WorkerConfigMigration() {}

    private static void requireSection(YamlConfiguration yaml, String path) {
        if (yaml.contains(path) && !yaml.isConfigurationSection(path))
            throw new IllegalArgumentException("Expected section " + path);
    }

    static void importLegacy(Path folder) throws IOException {
        Path old = folder.resolveSibling("ChampionshipsBingoWorker");
        if (!Files.notExists(folder.resolve("config.yml"))
                || !Files.isRegularFile(old.resolve("config.yml"))) return;
        if (Files.isSymbolicLink(old) || Files.isSymbolicLink(folder))
            throw new IOException("Linked worker data directory");
        Files.createDirectories(folder);
        // Copy the durable release proofs before publishing the configuration.
        for (String item : java.util.List.of("matches", "outbox", "test-releases", "config.yml")) {
            var source = old.resolve(item);
            if (!Files.exists(source)) continue;
            try (var paths = Files.walk(source)) {
                for (var file : paths.toList()) {
                    if (Files.isSymbolicLink(file))
                        throw new IOException("Unexpected link in legacy state");
                    var target = folder.resolve(old.relativize(file));
                    if (Files.isSymbolicLink(target))
                        throw new IOException("Linked worker destination: " + target);
                    if (Files.isDirectory(file)) Files.createDirectories(target);
                    else if (Files.notExists(target))
                        Files.copy(file, target, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES);
                    else if (Files.mismatch(file, target) != -1)
                        throw new IOException("Conflicting worker state: " + target);
                }
            }
        }
    }

    static void migrateIfNeeded(Path configFile, Path worldContainer) throws IOException {
        var yaml = new YamlConfiguration();
        try {
            yaml.load(configFile.toFile());
        } catch (InvalidConfigurationException invalid) {
            throw new IOException("Invalid config.yml", invalid);
        }
        ConfigUpgrade.requireVersion(yaml.get(ConfigUpgrade.VERSION), 2);
        String original = yaml.saveToString();
        for (String key : java.util.List.of("worlds", "worlds.seed-filter", "seed-filter", "slots"))
            requireSection(yaml, key);
        var filter = yaml.getConfigurationSection("worlds.seed-filter");
        if (filter != null)
            for (String key : filter.getKeys(false))
                if (!yaml.contains("seed-filter." + key))
                    yaml.set("seed-filter." + key, filter.get(key));
        yaml.set("worlds", null);
        String seed = yaml.getString("seed-filter.seed-file");
        if (seed == null || seed.equals(".bingo-seed"))
            yaml.set("seed-filter.seed-file", ".world-seed");
        if ("bingo-workers".equals(yaml.getString("redis.consumer-group")))
            yaml.set("redis.consumer-group", "world-workers");
        for (var game : GameType.values()) {
            var path = "slots." + game.slotId() + ".";
            requireSection(yaml, "slots." + game.slotId());
            requireSection(yaml, path + "world");
            for (var dim : java.util.List.of("overworld", "nether", "end"))
                requireSection(yaml, path + "world." + dim);
            var defaults = WorldBorderConfig.values(WorldBorderSpec.defaults(game));
            for (int i = 0; i < 6; i++) {
                var legacy = path + (i < 3 ? "diameters" : "pregen-radii");
                var key = path + "world." + WorldBorderConfig.KEYS.get(i);
                if (yaml.contains(key)) continue;
                Object value = defaults.get(i);
                if (yaml.contains(legacy)) {
                    var values = yaml.getList(legacy);
                    if (values == null || values.size() != 3)
                        throw new IllegalArgumentException(
                                "Expected three dimensions at " + legacy);
                    value = values.get(i % 3);
                }
                yaml.set(key, value);
            }
            WorkerConfig.borders(yaml, game);
            yaml.set(path + "diameters", null);
            yaml.set(path + "pregen-radii", null);
        }
        WorkerConfig.SeedFilterConfig.load(yaml);
        String updated = yaml.saveToString();
        if (!original.equals(updated)) ConfigUpgrade.replace(configFile, updated);
        if (".world-seed".equals(yaml.getString("seed-filter.seed-file"))) {
            migrateSeed(worldContainer.toAbsolutePath().normalize());
        }
    }

    private static void migrateSeed(Path container) throws IOException {
        Path legacy = container.resolve(".bingo-seed");
        Path current = container.resolve(".world-seed");
        if (Files.isSymbolicLink(container)
                || !Files.isRegularFile(legacy, LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.notExists(current, LinkOption.NOFOLLOW_LINKS)) Files.move(legacy, current);
        else if (Files.isRegularFile(current, LinkOption.NOFOLLOW_LINKS))
            Files.deleteIfExists(legacy);
    }
}
