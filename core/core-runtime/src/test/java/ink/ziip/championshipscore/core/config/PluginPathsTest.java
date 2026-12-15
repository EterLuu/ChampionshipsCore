package ink.ziip.championshipscore.core.config;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;

class PluginPathsTest {
    @Test
    void resolvesRelativeToDataFolderWithoutCreatingDirectories(@TempDir Path root)
            throws Exception {
        var p = PluginPaths.of(root);
        assertEquals(root.resolve("config.yml"), p.configFile());
        assertEquals(root.resolve("config/gui.yml"), p.guiFile());
        assertEquals(root.resolve("config/rules.yml"), p.rulesFile());
        assertEquals(root.resolve("config/message.yml"), p.messageFile());
        assertEquals(root.resolve("config/games.yml"), p.gamesFile());
        assertEquals(root.resolve("config/scoreboards.yml"), p.scoreboardsFile());
        assertEquals(
                root.resolve("state/cache/buildmart-blueprints"), p.buildMartBlueprintCacheDir());
        assertEquals(Path.of("config/games.yml"), PluginPaths.RELATIVE.gamesFile());
        assertEquals(
                Path.of("state/cache/buildmart-blueprints"),
                PluginPaths.RELATIVE.buildMartBlueprintCacheDir());
        assertEquals(root.resolve("games/bingo/areas"), p.bingoAreasDir());
        assertEquals(root.resolve("games/buildmart/blueprints"), p.buildMartBlueprintsDir());
        assertEquals(root.resolve("games/iamnotarobot/structures"), p.robotStructuresDir());
        assertEquals(root.resolve("games/iamnotarobot/slider-maps.yml"), p.robotSliderMapsFile());
        assertEquals(
                root.resolve("games/riptiderush/introduction.yml"), p.riptideIntroductionFile());
        assertEquals(root.resolve("templates"), p.templatesDir());
        assertEquals(root.resolve("state/redis-instance-id"), p.redisInstanceIdFile());
        assertEquals(root.resolve("state/pending-point-transactions.wal"), p.pointWalFile());
        assertEquals(root.resolve("state/championships.db"), p.sqliteFile());
        assertEquals(root.resolve("state/audits/buildmart"), p.buildMartAuditsDir());
        assertEquals(root.resolve("state/exports"), p.exportsDir());
        assertEquals(root.resolve("state/prepare-sessions"), p.prepareSessionsDir());
        assertEquals(root.resolve("state/world-repair-backups"), p.worldRepairBackupsDir());
        assertEquals(root.resolve("logs/archive"), p.archiveDir());
        assertEquals(root.resolve("logs/championshipscore.log"), p.logFile());
        try (var entries = Files.list(root)) {
            assertEquals(0, entries.count());
        }
    }

    @Test
    void defaultsUseCanonicalNamesAndUnifiedHeaders() throws Exception {
        var config = BundledYaml.load("config.yml");
        assertEquals(27, config.getInt("dont-edit-this.version"));
        assertEquals("state/championships.db", config.getString("database.sqlite-file"));
        for (String path :
                List.of(
                        "formal-events",
                        "daily",
                        "leaderboard-sync.enabled-games",
                        "parkourtag",
                        "enabled-games")) assertFalse(config.contains(path));
        var games = GamesConfig.parse(BundledYaml.load("games.yml"));
        assertEquals(Set.of(GameTypeEnum.values()), games.entries().keySet());
        assertTrue(
                games.entries().values().stream().allMatch(GamesConfigSnapshot.GameEntry::enabled));
        assertEquals(1, BundledYaml.load("scoreboards.yml").getInt("dont-edit-this.version"));
        assertEquals(2, BundledYaml.load("rules.yml").getInt("dont-edit-this.version"));
    }
}
