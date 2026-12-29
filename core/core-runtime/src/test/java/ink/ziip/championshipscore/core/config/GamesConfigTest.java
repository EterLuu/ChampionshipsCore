package ink.ziip.championshipscore.core.config;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.manager.ConfigurationManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;

@ExtendWith(ConfigurationStateExtension.class)
class GamesConfigTest {
    @Test
    void frostHunterValidatesRulesAndTeamTotals() {
        var defaults = GamesConfig.defaults().frostHunter();
        assertEquals(
                new GamesConfigSnapshot.FrostHunterRules(
                        180, 30, 20, 5, 5, 60, 50, 5, 15, 5, 2, 5, 10, 0, 0),
                defaults.rules());
        assertEquals(
                new GamesConfigSnapshot.FrostHunterScoring(
                        28,
                        12,
                        20,
                        16,
                        List.of(
                                320, 272, 236, 204, 180, 160, 140, 124, 108, 92, 76, 64, 52, 40, 28,
                                16)),
                defaults.scoring());
        assertThrows(
                UnsupportedOperationException.class,
                () -> defaults.scoring().placementTeamTotals().clear());
        var doc = BundledYaml.load("games.yml");
        var key = "games.FrostHunter.";
        assertEquals(
                Set.of("freeze-kill", "finisher", "survive", "accuracy", "placement-team-totals"),
                doc.getConfigurationSection(key + "scoring").getKeys(false));
        for (var entry :
                Map.of(
                                "rules.initial-heat",
                                101,
                                "rules.heat-decay-per-second",
                                0,
                                "rules.melee-chill-heat",
                                -1,
                                "rules.melee-rescue-heat",
                                101,
                                "rules.overtime-shrink-seconds",
                                21,
                                "scoring.finisher",
                                -1,
                                "scoring.accuracy",
                                -1,
                                "scoring.freeze-kill",
                                -1,
                                "rules.border-cold-seconds",
                                0,
                                "rules.default-timer",
                                0)
                        .entrySet()) {
            var path = key + entry.getKey();
            var old = doc.get(path);
            doc.set(path, entry.getValue());
            assertThrows(IllegalArgumentException.class, () -> GamesConfig.parse(doc), path);
            doc.set(path, old);
        }
        for (var invalid : List.of(List.of(), List.of(1, 2), List.of(1, -1), List.of("1"))) {
            doc.set(key + "scoring.placement-team-totals", invalid);
            assertThrows(IllegalArgumentException.class, () -> GamesConfig.parse(doc));
        }
        doc.set(key + "scoring.placement-team-totals", List.of(4, 4, 0));
        assertEquals(
                List.of(4, 4, 0),
                GamesConfig.parse(doc).frostHunter().scoring().placementTeamTotals());
    }

    @Test
    void typedDefaultsHaveNoMutableYamlReferences() {
        var doc = BundledYaml.load("games.yml");
        var snapshot = GamesConfig.parse(doc);
        assertEquals(23, snapshot.entries().size());
        assertEquals(600, snapshot.skyBlockle().rules().defaultTimer());
        assertEquals(240, snapshot.skyWars().rules().defaultTimer());
        assertEquals(0.35, snapshot.parkourWarrior().scoring().finalMultipliers().normal());
        assertEquals(15, doc.get("games.HotyCodyDusky.scoring.team-wipe"));
        assertEquals(8, doc.get("games.HotyCodyDusky.scoring.frenzy-escape"));
        assertEquals(
                new GamesConfigSnapshot.HotyCodyDuskyScoring(
                        12, 12, 15, 8, List.of(40, 30, 22, 15, 10)),
                snapshot.hotyCodyDusky().scoring());
        assertEquals(7, snapshot.buildMart().scoring().goldenScoreStars());
        assertEquals(4, snapshot.parkourTag().rules().maxChaserTimes());
        assertEquals(15, snapshot.bingo().rules().remix().chance());
        assertEquals(4, snapshot.sulfurSoccer().rules().shootoutAttempts());
        doc.set("games.AceRace.scoring.bonuses", List.of(1));
        assertEquals(List.of(320, 260, 200, 140, 80, 35), snapshot.aceRace().scoring().bonuses());
        assertThrows(
                UnsupportedOperationException.class,
                () -> snapshot.bingo().rules().cards().difficultyWeights().clear());
        assertThrows(
                UnsupportedOperationException.class,
                () -> snapshot.tntRun().scoring().placementBonuses().clear());
    }

    @Test
    void hotyCodyDuskyDefaultsOnlyMissingV2Scores() {
        var doc = BundledYaml.load("games.yml");
        String prefix = "games.HotyCodyDusky.scoring.";
        var ranks = List.of(25, 20, 15);
        doc.set(prefix + "round-survive", 10);
        doc.set(prefix + "wave-survive", 7);
        doc.set(prefix + "ranking-bonuses", ranks);
        doc.set(prefix + "team-wipe", null);
        doc.set(prefix + "frenzy-escape", null);
        assertEquals(
                new GamesConfigSnapshot.HotyCodyDuskyScoring(10, 7, 15, 8, ranks),
                GamesConfig.parse(doc).hotyCodyDusky().scoring());

        doc.set(prefix + "team-wipe", 0);
        doc.set(prefix + "frenzy-escape", 3);
        assertEquals(
                new GamesConfigSnapshot.HotyCodyDuskyScoring(10, 7, 0, 3, ranks),
                GamesConfig.parse(doc).hotyCodyDusky().scoring());
    }

    @Test
    void legacyHotyCodyDuskyConstructorKeepsWaveRateForWipesAndNoFrenzyBonus() {
        var ranks = List.of(25, 20, 15);
        assertEquals(
                new GamesConfigSnapshot.HotyCodyDuskyScoring(10, 7, 7, 0, ranks),
                new GamesConfigSnapshot.HotyCodyDuskyScoring(10, 7, ranks));
    }

    @Test
    void malformedCatalogNeverReplacesTheLastValidSnapshot() throws Exception {
        var games = new GamesConfig(allocate(TestPlugin.class));
        games.loadFromConfiguration(BundledYaml.load("games.yml"));
        var previous = games.snapshot();
        var cases =
                Map.ofEntries(
                        Map.entry("dont-edit-this.version", 3),
                        Map.entry("games.Other", true),
                        Map.entry("games.SkyWars.enabled", "true"),
                        Map.entry("games.Bingo.formal-maps", List.of(1)),
                        Map.entry("games.ParkourTag.rules.max-chaser-times", 0),
                        Map.entry("games.Dodgebolt.daily.enabled", true),
                        Map.entry("games.AceRace.daily.max-players", 17),
                        Map.entry("games.Bingo.rules.daily-vote.seconds", 0),
                        Map.entry("games.Bingo.rules.daily-vote.genesis-seconds", 1),
                        Map.entry("games.Bingo.rules.daily-vote.genesis-options", 0),
                        Map.entry("games.Bingo.rules.remix.chance", 101),
                        Map.entry("games.Bingo.rules.cards.difficulty-weights", List.of(1, 2, 3)),
                        Map.entry("games.Dodgebolt.scoring.champion-team-points", -1),
                        Map.entry("games.HotyCodyDusky.scoring.team-wipe", -1),
                        Map.entry("games.HotyCodyDusky.scoring.frenzy-escape", "bad"),
                        Map.entry("games.BuildMart.scoring.ranking-bonuses", List.of(1, -1)),
                        Map.entry("games.TNTRun.rules.default-timer", 1.5),
                        Map.entry(
                                "games.CraftingFeast.scoring.order-point-multiplier", Double.NaN));
        for (var entry : cases.entrySet()) {
            var invalid = BundledYaml.load("games.yml");
            invalid.set(entry.getKey(), entry.getValue());
            assertThrows(
                    IllegalArgumentException.class,
                    () -> games.loadFromConfiguration(invalid),
                    entry.getKey());
            assertSame(previous, games.snapshot());
        }
        var missing = BundledYaml.load("games.yml");
        missing.set("games.IAmNotARobot", null);
        assertThrows(IllegalArgumentException.class, () -> games.loadFromConfiguration(missing));
    }

    @Test
    void managerPublishesOnlyValidatedPairs(@TempDir Path root) throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", root.toFile());
        set(plugin, "classLoader", getClass().getClassLoader());
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        set(plugin, "logger", logger);
        var manager = new ConfigurationManager(plugin);
        // Inventory validation requires a live Paper material registry.
        manager.getConfigs()
                .removeIf(
                        ink.ziip.championshipscore.core.config.message.GuiConfig.class::isInstance);
        manager.load();
        var core = manager.getCCConfig();
        var games = manager.getGamesConfig();
        var previous = games.snapshot();
        var introductions = manager.getGameIntroductions();
        var changed = BundledYaml.load("games.yml");
        changed.set("games.Bingo.enabled", false);
        changed.set("games.Bingo.daily.enabled", false);
        changed.set("games.Bingo.leaderboard-sync", false);
        changed.set("games.Bingo.formal-maps", List.of("custom"));
        changed.set("games.ParkourTag.rules.max-chaser-times", 9);
        changed.set("games.AceRace.daily.concurrent-instances", 4);
        changed.save(plugin.paths().gamesFile().toFile());
        var main = BundledYaml.load("config.yml");
        main.set("weighted-score.round-multipliers", List.of(-1));
        main.save(plugin.paths().configFile().toFile());
        assertFalse(manager.reload());
        assertSame(previous, games.snapshot());
        assertSame(introductions, manager.getGameIntroductions());
        assertTrue(CCConfig.ENABLED_GAMES.contains("Bingo"));
        assertEquals(4, CCConfig.PARKOUR_TAG_MAX_CHASER_TIMES);
        main.set("weighted-score.round-multipliers", List.of(1));
        main.set("max-players", 123);
        main.save(plugin.paths().configFile().toFile());
        assertTrue(manager.reload());
        assertSame(core.snapshot().games(), games.snapshot());
        assertEquals(List.of("custom"), core.formalEventMaps(GameTypeEnum.Bingo));
        assertEquals(9, CCConfig.PARKOUR_TAG_MAX_CHASER_TIMES);
        assertEquals(4, core.dailyGame(GameTypeEnum.AceRace).concurrentInstances());
        assertFalse(CCConfig.ENABLED_GAMES.contains("Bingo"));
        assertFalse(CCConfig.DAILY_ENABLED_GAMES.contains("Bingo"));
        assertFalse(CCConfig.WEB_LEADERBOARD_SYNC_ENABLED_GAMES.contains("Bingo"));
        main.set("max-players", 321);
        main.save(plugin.paths().configFile().toFile());
        changed.set("games.AceRace", null);
        changed.save(plugin.paths().gamesFile().toFile());
        assertFalse(manager.reload());
        assertEquals(123, CCConfig.MAX_PLAYERS);
        assertEquals(List.of("custom"), core.formalEventMaps(GameTypeEnum.Bingo));
    }
}
