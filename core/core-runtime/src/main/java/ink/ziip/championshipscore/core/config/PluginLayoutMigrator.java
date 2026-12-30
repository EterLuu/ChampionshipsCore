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
        for (var file :
                java.util.List.of(
                        paths.configFile(),
                        paths.gamesFile(),
                        paths.guiFile(),
                        paths.messageFile(),
                        paths.rulesFile(),
                        paths.scoreboardsFile())) renameFrostbiteShowdown(file);
        addCatalogEntries(
                paths.messageFile(),
                "admin.command.map-install",
                "studio.template.rollback-error",
                "logs.games.RiptideRush.introduction",
                "catalog.games.FrostHunter",
                "games.FrostHunter",
                "studio.games.FrostHunter");
        addCatalogEntries(paths.guiFile(), "map-editor.menus.step-list.games.FrostHunter");
        addCatalogEntries(paths.rulesFile(), "games.FrostHunter");
        addCatalogEntries(paths.scoreboardsFile(), "boards.games.FrostHunter");
        migrateWorldGames(paths);
        if (!Files.isDirectory(paths.templatesDir(), NOFOLLOW_LINKS)) return;
        var store = new MapTemplateStore(root);
        for (var game : GameTypeEnum.values()) {
            if (!TemplateConsumptionMode.isTemplateManaged(game)) continue;
            for (var name : store.listMaps(game))
                upgradeMap(store.draftGenerationConfigFile(new MapTemplateId(game, name)), game);
        }
    }

    private static final java.util.regex.Pattern FORMER_FROSTBITE_NAME =
            java.util.regex.Pattern.compile(
                    "(?m)^([ \\t]*(?:- )?)(['\"]?)"
                            + GameTypeEnum.LEGACY_FROSTBITE_SHOWDOWN
                            + "\\2(?=[ \\t]*(?::|\\r?$))");

    /** Renames section keys and list items in place, keeping order, comments and custom values. */
    private static void renameFrostbiteShowdown(Path file) throws IOException {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) return;
        String yaml = Files.readString(file);
        String renamed =
                FORMER_FROSTBITE_NAME
                        .matcher(yaml)
                        .replaceAll("$1$2" + GameTypeEnum.FrostbiteShowdown.name() + "$2");
        if (!renamed.equals(yaml)) ConfigUpgrade.replace(file, renamed);
    }

    private static final String LEGACY_HUNT_MODE = "games.MineHunt.rules.execution-mode";

    // The root must be durable before removing the former per-game mode. Retrying a partial
    // migration preserves an explicit destination value, including operator overrides.
    private static void migrateWorldGames(PluginPaths paths) throws IOException {
        var catalog = new YamlConfiguration();
        if (Files.exists(paths.gamesFile())) {
            try {
                catalog.load(paths.gamesFile().toFile());
            } catch (InvalidConfigurationException e) {
                throw new IOException("Invalid games.yml", e);
            }
        }
        var mode = catalog.get(LEGACY_HUNT_MODE);
        if (mode != null && Files.notExists(paths.configFile())) {
            var root = bundled("config.yml");
            root.set("world-games.minehunt.execution-mode", mode);
            ConfigUpgrade.replace(paths.configFile(), root.saveToString());
        }
        apply(
                paths.configFile(),
                yaml -> {
                    if (!yaml.contains("bingo") && !yaml.contains("world-games") && mode == null)
                        return false;
                    for (var path : java.util.List.of("bingo", "world-games"))
                        if (yaml.contains(path) && !yaml.isConfigurationSection(path))
                            throw new IllegalArgumentException("Expected section " + path);
                    var values = new java.util.LinkedHashMap<String, Object>();
                    var old = yaml.getConfigurationSection("bingo");
                    if (old != null)
                        old.getValues(true)
                                .forEach(
                                        (key, value) -> {
                                            if (!(value
                                                    instanceof
                                                    org.bukkit.configuration.ConfigurationSection))
                                                values.put(key, value);
                                        });
                    boolean changed =
                            ConfigUpgrade.migrateWorldGames(values, yaml::contains, yaml::set);
                    if (mode != null && !yaml.contains("world-games.minehunt.execution-mode")) {
                        yaml.set("world-games.minehunt.execution-mode", mode);
                        changed = true;
                    }
                    return merge(yaml, bundled("config.yml"), "world-games") || changed;
                });
        BingoMessageMigration.migrate(paths, catalog);
        WorldGameMigration.migrate(paths, catalog);
        addCatalogEntries(paths.guiFile(), "games.MineHunt");
        apply(
                paths.guiFile(),
                yaml -> {
                    String prefix = "daily.menus.statistics-screen.items.metric.states";
                    if (!yaml.isConfigurationSection(prefix)) return false;
                    var source = bundled("gui.yml");
                    boolean changed = false;
                    for (var key : source.getConfigurationSection(prefix).getKeys(false))
                        if (key.startsWith("minehunt-"))
                            changed |= merge(yaml, source, prefix + "." + key);
                    return changed;
                });
        addCatalogEntries(
                paths.messageFile(),
                "catalog.games.MineHunt",
                "games.MineHunt",
                "admin.world.command.border",
                "logs.transport.world");
        addCatalogEntries(paths.rulesFile(), "games.MineHunt");
        addCatalogEntries(paths.scoreboardsFile(), "boards.games.MineHunt");
    }

    private static void addCatalogEntries(Path file, String... sections) throws IOException {
        apply(
                file,
                yaml -> {
                    var defaults = bundled(file.getFileName().toString());
                    boolean changed = false;
                    for (var section : sections)
                        if (yaml.isConfigurationSection(
                                section.substring(0, section.lastIndexOf('.'))))
                            changed |= merge(yaml, defaults, section);
                    return changed;
                });
    }

    static boolean merge(YamlConfiguration target, YamlConfiguration defaults, String path) {
        boolean changed = false;
        var section =
                java.util.Objects.requireNonNull(defaults.getConfigurationSection(path), path);
        for (var key : section.getKeys(true)) {
            String full = path + "." + key;
            if (target.contains(full)) continue;
            if (section.isConfigurationSection(key)) target.createSection(full);
            else target.set(full, section.get(key));
            changed = true;
        }
        return changed;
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
