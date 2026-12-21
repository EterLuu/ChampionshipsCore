package ink.ziip.championshipscore.games.bingo.game;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.bingo.task.EventTask;
import ink.ziip.championshipscore.games.bingo.task.TaskGenerator;
import ink.ziip.championshipscore.games.bingo.task.pool.*;
import ink.ziip.championshipscore.games.bingo.task.pool.Difficulty;
import ink.ziip.championshipscore.games.bingo.task.pool.Dimension;
import ink.ziip.championshipscore.games.bingo.task.pool.TagFilters;
import ink.ziip.championshipscore.games.bingo.task.pool.TaskPool;
import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

class BingoRoundPlanTest {
    @Test
    void formalMatchUsesConfiguredTierWeightsAndDailyUsesTheVote() throws Exception {
        var pool = TaskPool.builder();
        for (int i = 0; i < 9; i++) {
            pool.event(
                    new EventTask("eat", "easy-" + i, 1, Dimension.OVERWORLD),
                    Difficulty.EASY,
                    null);
            pool.event(
                    new EventTask("eat", "hard-" + i, 1, Dimension.OVERWORLD),
                    Difficulty.VERY_HARD,
                    null);
        }
        var generator =
                new TaskGenerator(
                        pool.build(),
                        TagFilters.EMPTY,
                        new int[] {0, 0, 0, 0, 1},
                        Set.of(),
                        ignored -> false);
        var config =
                new BingoConfig(
                        allocate(ink.ziip.championshipscore.support.TestPlugin.class), "bingo");
        BundledYaml.settings(
                config, Map.of("Bingo.rules.card-width", 3, "Bingo.presets.bingo.timer", 720));

        var vote =
                new BingoVariantRules(BingoMode.POINTS, BingoDifficulty.EASY, 1, BingoRemix.NONE);
        ChampionshipTeam team =
                new ChampionshipTeam(
                        -1, "red", "red", "#ff0000", Set.of(UUID.randomUUID()), null) {};
        for (var mode : List.of(GameRunMode.GAME, GameRunMode.EVENT, GameRunMode.DAILY)) {
            var plan = BingoRoundPlan.create(generator, config, mode, vote, List.of(team), 42);
            var prefix = mode == GameRunMode.DAILY ? "easy-" : "hard-";
            assertTrue(
                    plan.round().layout().stream()
                            .allMatch(task -> ((EventTask) task.data).param().startsWith(prefix)),
                    mode.name());
        }
    }
}
