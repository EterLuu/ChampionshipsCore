package ink.ziip.championshipscore.core.config;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.manager.GameIntroductions;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarConfiguration;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.core.world.template.TemplateAssets;
import ink.ziip.championshipscore.core.world.template.TemplateConfigNormalizer;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.config.ConfigUpgrade;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;

/**
 * One-way bootstrap migration. A populated destination always wins, even after an interrupted run.
 */
public final class PluginLayoutMigrator {
    private PluginLayoutMigrator() {}

    public static void migrate(Path root) throws IOException {
        var paths = PluginPaths.of(root);
        for (Path file :
                List.of(
                        paths.guiFile(),
                        paths.messageFile(),
                        paths.rulesFile(),
                        paths.configDir().resolve(LEGACY_SCHEDULE),
                        paths.scoreboardsFile(),
                        paths.pointWalFile(),
                        paths.redisInstanceIdFile(),
                        paths.mutesFile(),
                        paths.activeEventFile())) {
            move(root.resolve(file.getFileName()), file);
        }
        move(
                root.resolve("pending-point-transactions.yml"),
                paths.stateDir().resolve("pending-point-transactions.yml"));
        move(root.resolve("prepare_sessions"), paths.prepareSessionsDir());
        move(root.resolve("exports"), paths.exportsDir());
        move(root.resolve("world-repair-backups"), paths.worldRepairBackupsDir());
        move(root.resolve("bingo"), paths.bingoDir());
        if (directory(root.resolve("test"))) {
            move(root.resolve("test/events"), paths.testEventsDir());
            for (String name :
                    List.of("identity-reservations.tsv", "lease-nonces.tsv", "developers"))
                move(root.resolve("test").resolve(name), paths.testStateDir().resolve(name));
        }
        if (directory(root.resolve("buildmart")))
            move(root.resolve("buildmart/blueprints"), paths.buildMartBlueprintsDir());
        Path robot = root.resolve("iamnotarobot");
        if (directory(robot)) {
            move(robot.resolve("slider-maps.yml"), paths.robotSliderMapsFile());
            move(
                    robot.resolve("verification.schem"),
                    paths.robotStructuresDir().resolve("verification.schem"));
            try (var entries = Files.newDirectoryStream(robot, "verification*.nbt")) {
                for (Path file : entries)
                    if (Files.isRegularFile(file, NOFOLLOW_LINKS))
                        move(file, paths.robotStructuresDir().resolve(file.getFileName()));
            }
        }
        Path introduction = root.resolve("riptiderush/introduction");
        if (directory(introduction.getParent()) && directory(introduction)) {
            move(introduction.resolve("arena.yml"), paths.riptideIntroductionFile());
            removeEmpty(introduction);
        }
        for (String name : List.of("test", "riptiderush", "buildmart", "iamnotarobot"))
            removeEmpty(root.resolve(name));
        relocateBlueprints(paths);
        upgradeMain(paths);
        upgradeRules(paths);
        upgradeScoreboards(paths.scoreboardsFile());
        if (directory(paths.configDir())) {
            upgradeGui(paths.guiFile());
            upgradeMessages(paths.messageFile());
        }
        retireProjections(paths);
        upgradeMaps(paths);
    }

    private static void upgradeMaps(PluginPaths paths) throws IOException {
        if (directory(paths.gamesDir())) {
            if (directory(paths.bingoDir()) && directory(paths.bingoAreasDir())) {
                try (var entries = Files.newDirectoryStream(paths.bingoAreasDir(), "*.yml")) {
                    for (var file : entries) upgradeMap(file, GameTypeEnum.Bingo);
                }
            }
            var introduction = paths.riptideIntroductionFile();
            if (directory(introduction.getParent())) upgradeMap(introduction, null);
        }
        if (!directory(paths.templatesDir())) return;
        var store = new MapTemplateStore(paths.root());
        for (var game : GameTypeEnum.values()) {
            if (!TemplateConsumptionMode.isTemplateManaged(game)) continue;
            // Published revisions stay immutable. The editor upgrades them when creating a draft.
            for (var name : store.listMaps(game))
                upgradeMap(store.draftConfigFile(new MapTemplateId(game, name)), game);
        }
    }

    private static void upgradeMap(Path file, GameTypeEnum game) throws IOException {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) return;
        var yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (InvalidConfigurationException invalid) {
            // Leave malformed files untouched for the owning map loader to report.
            return;
        }
        if (!(yaml.get("dont-edit-this.version") instanceof Integer version)
                || version < 1
                || version > TemplateConfigNormalizer.legacyMaxVersion(game)) return;
        if (TemplateConfigNormalizer.normalizeMapYaml(game, yaml, null)) saveUpgrade(file, yaml);
    }

    /** Only remove verified, byte-identical projections of a complete published template. */
    private static void retireProjections(PluginPaths paths) throws IOException {
        var store = new MapTemplateStore(paths.root());
        for (var game : GameTypeEnum.values()) {
            if (!TemplateConsumptionMode.isTemplateManaged(game)) continue;
            Path legacy = paths.root().resolve(MapTemplateId.gameDirectory(game));
            if (!directory(legacy)) continue;
            Path configs =
                    switch (game) {
                        case IAmNotARobot, BuildMart, CraftingFeast -> legacy.resolve("areas");
                        default -> legacy;
                    };
            if (directory(configs)) {
                for (String name : store.listMaps(game)) {
                    var id = new MapTemplateId(game, name);
                    Path file = configs.resolve(name + ".yml");
                    if (!Files.isRegularFile(file, NOFOLLOW_LINKS)
                            || !store.hasPublishedRevision(id)) continue;
                    int revision = store.readManifest(id).orElseThrow().currentRevision();
                    Path published = store.revisionConfigFile(id, revision);
                    if (!Files.isRegularFile(published, NOFOLLOW_LINKS)
                            || Files.mismatch(file, published) != -1) continue;
                    TemplateAssets.retireProjections(
                            paths.root(), id, store.revisionAssetsDir(id, revision));
                    Files.delete(file);
                }
            }
            removeEmpty(configs);
            removeEmpty(legacy.resolve("schematics"));
            if (game == GameTypeEnum.BuildMart) removeEmpty(legacy.resolve("material-manifests"));
            removeEmpty(legacy);
        }
    }

    private static boolean directory(Path path) {
        return Files.isDirectory(path, NOFOLLOW_LINKS);
    }

    private static void move(Path from, Path to) throws IOException {
        if (Files.isSymbolicLink(from) || Files.notExists(from, NOFOLLOW_LINKS)) return;
        if (linked(to)) return;
        if (directory(from)) {
            if (Files.exists(to, NOFOLLOW_LINKS) && !directory(to)) return;
            try (var children = Files.newDirectoryStream(from)) {
                for (var child : children) move(child, to.resolve(child.getFileName()));
            }
            removeEmpty(from);
            return;
        }
        if (!Files.isRegularFile(from, NOFOLLOW_LINKS) || Files.exists(to, NOFOLLOW_LINKS)) return;
        Files.createDirectories(to.getParent());
        try {
            Files.move(from, to);
        } catch (FileAlreadyExistsException ignored) {
            /* Another writer won. */
        }
    }

    private static void removeEmpty(Path path) throws IOException {
        if (!directory(path)) return;
        try {
            Files.delete(path);
        } catch (DirectoryNotEmptyException ignored) {
            /* Preserve operator files. */
        }
    }

    /**
     * v25 has strict version validation. Preserve custom values, including existing SQLite paths.
     */
    private static void upgradeMain(PluginPaths paths) throws IOException {
        Path file = paths.configFile();
        var yaml = Files.isRegularFile(file, NOFOLLOW_LINKS) ? read(file) : new YamlConfiguration();
        if (yaml.getInt(VERSION) == 25) upgradeV25(paths, yaml);
        upgradeGames(paths, yaml);
    }

    private static void upgradeV25(PluginPaths paths, YamlConfiguration yaml) {
        for (var game : List.of(GameTypeEnum.FrostbiteConquest, GameTypeEnum.FrostbiteFrenzy)) {
            String old = "formal-events." + game.commandName(),
                    next = "formal-events." + game.configurationName();
            if (yaml.contains(old) && !yaml.contains(next)) {
                yaml.set(next, yaml.get(old));
                yaml.set(old, null);
            }
        }
        if (yaml.isList("enabled-games"))
            yaml.set(
                    "enabled-games",
                    yaml.getStringList("enabled-games").stream()
                            .map(
                                    name -> {
                                        var game = GameTypeEnum.fromCommand(name.trim());
                                        return game == null ? name : game.configurationName();
                                    })
                            .toList());
        if ("championships.db".equals(yaml.getString("database.sqlite-file", "championships.db"))) {
            Path legacy = paths.root().resolve("championships.db");
            yaml.set(
                    "database.sqlite-file",
                    Files.exists(legacy, NOFOLLOW_LINKS)
                            ? "championships.db"
                            : PluginPaths.RELATIVE.sqliteFile().toString());
        }
        yaml.set("dont-edit-this.version", 26);
    }

    private static final String LEGACY_SCHEDULE = "schedule-message.yml";
    private static final String VERSION = "dont-edit-this.version";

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

    private static YamlConfiguration read(Path file) throws IOException {
        var yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (InvalidConfigurationException e) {
            throw new IOException("Invalid " + file, e);
        }
        return yaml;
    }

    private static boolean linked(Path file) {
        for (Path p = file; p != null; p = p.getParent()) if (Files.isSymbolicLink(p)) return true;
        return false;
    }

    private static void relocateBlueprints(PluginPaths paths) throws IOException {
        var dir = paths.buildMartBlueprintsDir();
        var cache = paths.buildMartBlueprintCacheDir();
        if (!directory(dir) || linked(dir) || linked(cache)) return;
        try (var entries = Files.newDirectoryStream(dir, "*.ccbp")) {
            for (var binary : entries) {
                String name = binary.getFileName().toString();
                if (!Files.isRegularFile(binary, NOFOLLOW_LINKS)
                        || !Files.isRegularFile(
                                dir.resolve(name.substring(0, name.length() - 5) + ".yml"),
                                NOFOLLOW_LINKS)) continue;
                var target = cache.resolve(name);
                if (Files.isRegularFile(target, NOFOLLOW_LINKS)) Files.delete(binary);
                else move(binary, target);
            }
        }
    }

    private static void upgradeGames(PluginPaths paths, YamlConfiguration root) throws IOException {
        var file = paths.configFile();
        var target = paths.gamesFile();
        var bingo = paths.bingoDir().resolve("config.yml");
        int version = root.getInt(VERSION, 27);
        boolean legacyBingo = !linked(bingo) && Files.isRegularFile(bingo, NOFOLLOW_LINKS);
        if (version != 26 && !(version == 27 && legacyBingo)) return;
        if (linked(target))
            throw new IOException("Cannot migrate games through symbolic link " + target);
        boolean seed = Files.notExists(target, NOFOLLOW_LINKS);
        var games = seed ? bundled("games.yml") : read(target);
        if (seed && version == 26) copyGameOptions(root, games);
        if (legacyBingo) {
            var old = read(bingo);
            String prefix = "games.Bingo.rules.";
            for (String key :
                    List.of("locale", "prefix", "cards", "filters", "daily-vote", "remix"))
                overlay(old, key, games, prefix + key);
            // The retired file used probabilities in [0,1]. The catalog uses percentages.
            if (old.get("remix.chance") instanceof Number chance && chance.doubleValue() <= 1) {
                games.set(
                        prefix + "remix.chance",
                        java.math.BigDecimal.valueOf(chance.doubleValue())
                                .movePointRight(2)
                                .doubleValue());
            }
        }
        GamesConfig.parse(games);
        if (seed || legacyBingo) saveUpgrade(target, games);
        if (legacyBingo) Files.delete(bingo);
        if (version == 26) {
            for (String key :
                    List.of("chat.player", "chat.refugee", "chat.spectator", "chat.daily")) {
                if (root.get(key) instanceof String text)
                    root.set(key, LegacyText.untranslateColorCodes(text));
            }
            for (String key :
                    List.of(
                            "enabled-games",
                            "formal-events",
                            "daily",
                            "leaderboard-sync.enabled-games",
                            "parkourtag")) root.set(key, null);
            root.set(VERSION, 27);
            LocationConfig.writeCoordinates(
                    root, "lobby.location", LocationConfig.lobby(root.get("lobby.location")));
            saveUpgrade(file, root);
        }
    }

    private static void overlay(
            YamlConfiguration source, String from, YamlConfiguration target, String to) {
        var section = source.getConfigurationSection(from);
        if (section == null) {
            if (source.isSet(from)) target.set(to, source.get(from));
            return;
        }
        if (!target.isConfigurationSection(to)) target.createSection(to);
        for (String key : section.getKeys(false))
            overlay(source, from + "." + key, target, to + "." + key);
    }

    private static void copyGameOptions(YamlConfiguration root, YamlConfiguration games)
            throws IOException {
        for (var pair :
                java.util.Map.of(
                                "enabled-games",
                                "enabled",
                                "daily.enabled-games",
                                "daily.enabled",
                                "leaderboard-sync.enabled-games",
                                "leaderboard-sync")
                        .entrySet()) {
            if (!root.contains(pair.getKey())) continue;
            var names = root.getList(pair.getKey());
            if (names == null) throw new IOException("Expected list at " + pair.getKey());
            var enabled = java.util.EnumSet.noneOf(GameTypeEnum.class);
            for (Object name : names) {
                var game = name instanceof String s ? GameTypeEnum.fromCommand(s.trim()) : null;
                if (game == null)
                    throw new IOException("Unknown game in " + pair.getKey() + ": " + name);
                enabled.add(game);
            }
            for (var game : GameTypeEnum.values())
                games.set(
                        "games." + game.configurationName() + "." + pair.getValue(),
                        enabled.contains(game));
        }
        for (var game : GameTypeEnum.values()) {
            String name = game.configurationName();
            String formal = "formal-events." + name + ".maps";
            if (!root.contains(formal)) formal = "formal-events." + game.commandName() + ".maps";
            overlay(root, formal, games, GamesConfig.formalMapsPath(game));
            String daily = "daily.games." + name;
            if (!root.contains(daily)) daily = "daily.games." + game.commandName();
            overlay(root, daily, games, "games." + name + ".daily");
        }
        overlay(
                root,
                "parkourtag.max-chaser-times",
                games,
                "games.ParkourTag.rules.max-chaser-times");
    }

    private static void upgradeRules(PluginPaths paths) throws IOException {
        var file = paths.rulesFile();
        var schedule = paths.configDir().resolve(LEGACY_SCHEDULE);
        if (linked(file) || linked(schedule)) return;
        boolean hasSchedule = Files.isRegularFile(schedule, NOFOLLOW_LINKS);
        var old = Files.isRegularFile(file, NOFOLLOW_LINKS) ? read(file) : null;
        if (old == null && !hasSchedule) return;
        int version = old == null ? 1 : old.getInt(VERSION, 1);
        if (version == 2 && !hasSchedule) return;
        if (version != 1 && version != 2)
            throw new IOException("Unsupported rules.yml version " + version);
        var rules = version == 2 ? old : bundled("rules.yml");
        if (old != null && version == 1) {
            overlay(old, "titles", rules, "titles");
            for (String key : old.getKeys(false)) {
                if (key.equals("titles") || key.equals("dont-edit-this")) continue;
                var game = GameTypeEnum.fromCommand(key);
                if (game == null) throw new IOException("Unknown game in rules.yml: " + key);
                overlay(old, key, rules, "games." + game.configurationName());
            }
        }
        if (hasSchedule) {
            var messages = read(schedule);
            for (String key : messages.getKeys(false)) {
                if (key.equals("dont-edit-this") || key.equals("config-version")) continue;
                String path = "schedule.next-round-soon";
                if (!key.equals("next-round-soon")) {
                    boolean points = key.endsWith("-points");
                    var game =
                            GameTypeEnum.fromCommand(
                                    points ? key.substring(0, key.length() - 7) : key);
                    if (game == null) throw new IOException("Unknown announcement " + key);
                    path =
                            "games."
                                    + game.configurationName()
                                    + ".announcement."
                                    + (points ? "points" : "introduction");
                }
                var lines = messages.getList(key);
                if (lines == null) throw new IOException("Expected list for " + key);
                var inner = new java.util.ArrayList<>(lines);
                if (!inner.isEmpty() && inner.getFirst() instanceof String first && isBorder(first))
                    inner.removeFirst();
                if (!inner.isEmpty() && inner.getLast() instanceof String last && isBorder(last))
                    inner.removeLast();
                rules.set(path, inner);
            }
        }
        GameIntroductions.parse(rules);
        saveUpgrade(file, rules);
        if (hasSchedule) Files.delete(schedule);
    }

    private static boolean isBorder(String text) {
        return ink.ziip.championshipscore.shared.presentation.ChatLineWidth.stripColors(text)
                .strip()
                .matches("━+");
    }

    private static void upgradeScoreboards(Path file) throws IOException {
        if (linked(file) || !Files.isRegularFile(file, NOFOLLOW_LINKS)) return;
        var yaml = read(file);
        if (!Integer.valueOf(1).equals(yaml.get("dont-edit-this.version", yaml.get("version"))))
            return;
        var boards = yaml.getConfigurationSection("boards");
        if (boards != null) {
            for (String path : boards.getKeys(true)) {
                Object value = boards.get(path);
                if (value instanceof String || value instanceof List<?>) {
                    Object upgraded = SidebarTokenMigration.upgrade(value);
                    if (!value.equals(upgraded)) boards.set(path, upgraded);
                }
            }
        }
        yaml.set("version", null);
        yaml.set("dont-edit-this.version", 2);
        SidebarConfiguration.parse(yaml);
        saveUpgrade(file, yaml);
    }

    private static void seedMissing(
            org.bukkit.configuration.ConfigurationSection target,
            org.bukkit.configuration.ConfigurationSection defaults) {
        for (String key : defaults.getKeys(false)) {
            var branch = defaults.getConfigurationSection(key);
            if (branch == null) {
                if (!target.isSet(key)) target.set(key, defaults.get(key));
            } else if (!target.isSet(key) || target.isConfigurationSection(key)) {
                var child = target.getConfigurationSection(key);
                seedMissing(child == null ? target.createSection(key) : child, branch);
            }
        }
    }

    private static void upgradeGui(Path file) throws IOException {
        if (linked(file) || !Files.isRegularFile(file, NOFOLLOW_LINKS)) return;
        // Leave unversioned operator files to the normal configuration loader.
        if (!Files.readString(file).contains("dont-edit-this")) return;
        var yaml = read(file);
        if (yaml.getInt(VERSION) != 64) return;
        for (String menu : List.of("prepare-toolbar", "step-list", "world-confirm"))
            yaml.set("map-editor.menus." + menu, null);
        seedMissing(yaml, bundled("gui.yml"));
        yaml.set(VERSION, 65);
        var errors = ink.ziip.championshipscore.core.config.message.GuiConfig.validate(yaml);
        if (!errors.isEmpty()) throw new IOException("Invalid gui.yml " + errors);
        saveUpgrade(file, yaml);
    }

    private static void upgradeMessages(Path file) throws IOException {
        if (linked(file) || !Files.isRegularFile(file, NOFOLLOW_LINKS)) return;
        var yaml = read(file);
        if (yaml.getInt(VERSION) == 75) {
            String key = "code-text.crafting-feast.start-preparation";
            if (MessageConfig.codeText("robot.start-preparation").equals(yaml.getString(key)))
                yaml.set(key, MessageConfig.codeText("crafting-feast.start-preparation"));
            yaml.set(VERSION, 76);
        }
        if (yaml.getInt(VERSION) != 76) return;
        seedMissing(yaml, bundled("message.yml"));
        yaml.set("map-editor.world-confirm", null);
        yaml.set(VERSION, 77);
        saveUpgrade(file, yaml);
    }

    private static void saveUpgrade(Path file, YamlConfiguration yaml) throws IOException {
        Files.createDirectories(file.getParent());
        ConfigUpgrade.replace(file, yaml.saveToString());
    }
}
