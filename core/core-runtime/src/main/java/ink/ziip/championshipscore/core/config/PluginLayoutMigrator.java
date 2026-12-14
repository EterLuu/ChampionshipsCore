package ink.ziip.championshipscore.core.config;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.core.world.template.TemplateAssets;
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
                        paths.scheduleMessageFile(),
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
        upgradeMain(paths);
        if (directory(paths.configDir())) upgradeMessages(paths.messageFile());
        retireProjections(paths);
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
        for (Path p = to; p != null; p = p.getParent()) {
            if (Files.isSymbolicLink(p)) return;
        }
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
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) return;
        var yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (InvalidConfigurationException e) {
            throw new IOException("Invalid config.yml", e);
        }
        if (yaml.getInt("dont-edit-this.version") != 25) return;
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
        saveUpgrade(file, yaml);
    }

    private static void upgradeMessages(Path file) throws IOException {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) return;
        var yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (InvalidConfigurationException e) {
            throw new IOException("Invalid message.yml", e);
        }
        if (yaml.getInt("dont-edit-this.version") != 75) return;
        // A duplicate in v75 shadowed the restaurant announcement with Robot's default.
        String key = "code-text.crafting-feast.start-preparation";
        if (MessageConfig.codeText("robot.start-preparation").equals(yaml.getString(key)))
            yaml.set(key, MessageConfig.codeText("crafting-feast.start-preparation"));
        yaml.set("dont-edit-this.version", 76);
        saveUpgrade(file, yaml);
    }

    private static void saveUpgrade(Path file, YamlConfiguration yaml) throws IOException {
        Path temp = Files.createTempFile(file.getParent(), ".config-", ".tmp");
        try {
            yaml.save(temp.toFile());
            Files.move(
                    temp,
                    file,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
