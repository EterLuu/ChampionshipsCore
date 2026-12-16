package ink.ziip.championshipscore.core.config;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.core.world.template.TemplateConfigNormalizer;
import ink.ziip.championshipscore.shared.config.ConfigUpgrade;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.*;

/** Preflight writable files before service assembly. Never rewrite published revisions. */
public final class PluginLayoutMigrator {
    private PluginLayoutMigrator() {}

    public static void migrate(Path root) throws IOException {
        var paths = PluginPaths.of(root);
        upgrade(paths.configFile(), 2);
        upgrade(paths.gamesFile(), 2);
        upgrade(paths.guiFile(), 2);
        upgrade(paths.messageFile(), 2);
        upgrade(paths.rulesFile(), 2);
        upgrade(paths.scoreboardsFile(), 2);
        Path languages = paths.bingoDir().resolve("lang");
        if (Files.isDirectory(languages, NOFOLLOW_LINKS)) {
            try (var entries = Files.newDirectoryStream(languages, "*.yml")) {
                for (Path language : entries) upgrade(language, 2);
            }
        }
        if (Files.isDirectory(paths.bingoAreasDir(), NOFOLLOW_LINKS)) {
            try (var entries = Files.newDirectoryStream(paths.bingoAreasDir(), "*.yml")) {
                for (Path area : entries) upgradeMap(area, GameTypeEnum.Bingo);
            }
        }
        upgradeMap(paths.riptideIntroductionFile(), null);
        if (!Files.isDirectory(paths.templatesDir(), NOFOLLOW_LINKS)) return;
        var store = new MapTemplateStore(root);
        for (var game : GameTypeEnum.values()) {
            if (!TemplateConsumptionMode.isTemplateManaged(game)) continue;
            for (var name : store.listMaps(game))
                upgradeMap(store.draftConfigFile(new MapTemplateId(game, name)), game);
        }
    }

    /** Register future per-file v -> v+1 steps in order. The baseline remains fixed. */
    @SafeVarargs
    private static void upgrade(
            Path file, int baseline, java.util.function.Consumer<YamlConfiguration>... steps)
            throws IOException {
        apply(
                file,
                yaml ->
                        ConfigUpgrade.upgrade(
                                yaml.get(ConfigUpgrade.VERSION),
                                baseline,
                                version -> yaml.set(ConfigUpgrade.VERSION, version),
                                java.util.Arrays.stream(steps)
                                        .map(step -> (Runnable) () -> step.accept(yaml))
                                        .toArray(Runnable[]::new)));
    }

    private static void upgradeMap(Path file, GameTypeEnum game) throws IOException {
        apply(file, yaml -> TemplateConfigNormalizer.normalizeMapYaml(game, yaml, null));
    }

    private static void apply(Path file, java.util.function.Predicate<YamlConfiguration> upgrade)
            throws IOException {
        if (Files.notExists(file, NOFOLLOW_LINKS)) return;
        for (Path p = file; p != null; p = p.getParent())
            if (Files.isSymbolicLink(p)) throw new IOException("Linked configuration: " + file);
        var yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
            if (upgrade.test(yaml)) ConfigUpgrade.replace(file, yaml.saveToString());
        } catch (InvalidConfigurationException invalid) {
            throw new IOException("Invalid YAML in " + file);
        } catch (IllegalArgumentException invalid) {
            throw new IOException(file + ": " + invalid.getMessage(), invalid);
        }
    }

    static YamlConfiguration bundled(String name) {
        try (var stream = PluginLayoutMigrator.class.getResourceAsStream("/" + name)) {
            if (stream == null) throw new IOException("Missing " + name);
            var yaml = new YamlConfiguration();
            yaml.loadFromString(
                    new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            return yaml;
        } catch (IOException | InvalidConfigurationException e) {
            throw new IllegalStateException("Invalid bundled " + name, e);
        }
    }
}
