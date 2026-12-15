package ink.ziip.championshipscore.core.config;

import java.nio.file.Path;
import java.util.Objects;

/** Paths are pure values. Each writer creates its own directories on demand. */
public record PluginPaths(Path root) {
    public PluginPaths {
        Objects.requireNonNull(root);
    }

    public static PluginPaths of(Path root) {
        return new PluginPaths(root);
    }

    public static final PluginPaths RELATIVE = of(Path.of(""));

    public Path configFile() {
        return root.resolve("config.yml");
    }

    public Path configDir() {
        return root.resolve("config");
    }

    public Path gamesDir() {
        return root.resolve("games");
    }

    public Path templatesDir() {
        return root.resolve("templates");
    }

    /** Pre-versioning snapshots, used for migration and legacy world repair only. */
    public Path legacyMapsDir() {
        return root.resolve("maps");
    }

    public Path stateDir() {
        return root.resolve("state");
    }

    public Path logsDir() {
        return root.resolve("logs");
    }

    public Path guiFile() {
        return configDir().resolve("gui.yml");
    }

    public Path messageFile() {
        return configDir().resolve("message.yml");
    }

    public Path rulesFile() {
        return configDir().resolve("rules.yml");
    }

    public Path gamesFile() {
        return configDir().resolve("games.yml");
    }

    public Path scoreboardsFile() {
        return configDir().resolve("scoreboards.yml");
    }

    public Path testStateDir() {
        return stateDir().resolve("test");
    }

    public Path robotStructureFile(String resource) {
        return robotStructuresDir().resolve(Path.of(resource).getFileName());
    }

    public Path testEventsDir() {
        return configDir().resolve("test/events");
    }

    public Path bingoDir() {
        return gamesDir().resolve("bingo");
    }

    public Path buildMartBlueprintsDir() {
        return gamesDir().resolve("buildmart/blueprints");
    }

    public Path robotDir() {
        return gamesDir().resolve("iamnotarobot");
    }

    public Path riptideIntroductionFile() {
        return gamesDir().resolve("riptiderush/introduction.yml");
    }

    public Path bingoAreasDir() {
        return bingoDir().resolve("areas");
    }

    public Path robotStructuresDir() {
        return robotDir().resolve("structures");
    }

    public Path robotSliderMapsFile() {
        return robotDir().resolve("slider-maps.yml");
    }

    public Path pointWalFile() {
        return stateDir().resolve("pending-point-transactions.wal");
    }

    public Path redisInstanceIdFile() {
        return stateDir().resolve("redis-instance-id");
    }

    public Path sqliteFile() {
        return stateDir().resolve("championships.db");
    }

    public Path exportsDir() {
        return stateDir().resolve("exports");
    }

    public Path prepareSessionsDir() {
        return stateDir().resolve("prepare-sessions");
    }

    public Path worldRepairBackupsDir() {
        return stateDir().resolve("world-repair-backups");
    }

    public Path buildMartBlueprintCacheDir() {
        return stateDir().resolve("cache/buildmart-blueprints");
    }

    public Path buildMartAuditsDir() {
        return stateDir().resolve("audits/buildmart");
    }

    public Path mutesFile() {
        return stateDir().resolve("mutes.yml");
    }

    public Path activeEventFile() {
        return stateDir().resolve("active-event.yml");
    }

    public Path logFile() {
        return logsDir().resolve("championshipscore.log");
    }

    public Path archiveDir() {
        return logsDir().resolve("archive");
    }
}
