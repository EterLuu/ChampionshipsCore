package ink.ziip.championshipscore.games.bingo.game;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.games.bingo.card.CardSize;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.bingo.task.ItemTask;
import ink.ziip.championshipscore.games.bingo.task.TaskData;
import ink.ziip.championshipscore.games.bingo.task.TaskGenerator;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.spi.game.GameRunMode;

import org.bukkit.Material;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** One set of generation settings for local play and remote manifest creation. */
public record BingoRoundPlan(long seed, int duration, BingoRound round) {
    public static BingoRoundPlan create(
            TaskGenerator generator,
            BingoConfig config,
            GameRunMode mode,
            BingoVariantRules requested,
            List<ChampionshipTeam> teams) {
        return create(
                generator,
                config,
                mode,
                requested,
                teams,
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
    }

    static BingoRoundPlan create(
            TaskGenerator generator,
            BingoConfig config,
            GameRunMode mode,
            BingoVariantRules requested,
            List<ChampionshipTeam> teams,
            long seed) {
        var settings = config.games().bingo();
        var variant =
                switch (mode) {
                    case DAILY, TEST, TEST_EVENT -> requested;
                    case EVENT, GAME -> BingoVariantRules.FIXED_POINTS;
                };
        var random = new SplittableRandom(seed);
        var size =
                switch (variant.remix()) {
                    case SPEEDRUN -> CardSize.X3;
                    case SCALE -> random.nextBoolean() ? CardSize.X3 : CardSize.X4;
                    default -> CardSize.fromWidth(settings.rules().cardWidth());
                };
        Set<TaskData.TaskType> types =
                Set.of(
                        TaskData.TaskType.ITEM,
                        TaskData.TaskType.ITEM_SET,
                        TaskData.TaskType.ADVANCEMENT,
                        TaskData.TaskType.STATISTIC,
                        TaskData.TaskType.EVENT);
        if (variant.remix() == BingoRemix.FEAST)
            types =
                    random.nextBoolean()
                            ? Set.of(TaskData.TaskType.ADVANCEMENT)
                            : Set.of(TaskData.TaskType.STATISTIC, TaskData.TaskType.EVENT);
        int endTasks = variant.difficulty().maxEndTasks();
        var excludes =
                endTasks == 0 || variant.remix() == BingoRemix.UPGRADE
                        ? Set.of("dim:the_end")
                        : Set.<String>of();
        var caps = endTasks > 0 ? Map.of("kill", 2, "dim:the_end", endTasks) : Map.of("kill", 2);
        int[] weights =
                switch (mode) {
                    case GAME, EVENT -> null; // Use the operator's cards.difficulty-weights.
                    case DAILY, TEST, TEST_EVENT -> variant.difficulty().tierWeights();
                };
        var generation =
                new TaskGenerator.GeneratorSettings(
                        seed,
                        types,
                        size,
                        excludes,
                        caps,
                        weights,
                        variant.remix() == BingoRemix.NETHER ? 0.5D : 0D,
                        variant.remix() == BingoRemix.COLORFUL,
                        variant.genesisItems().stream()
                                .map(Material::matchMaterial)
                                .filter(Objects::nonNull)
                                .map(ItemTask::new)
                                .map(TaskData.class::cast)
                                .toList());
        int duration =
                mode == GameRunMode.DAILY ? variant.dailyDurationSeconds() : config.getTimer();
        return new BingoRoundPlan(
                seed,
                duration,
                new BingoRound(
                        generation,
                        teams,
                        settings.scoring().pointsPerRank().stream()
                                .mapToInt(Integer::intValue)
                                .toArray(),
                        settings.scoring().lineBonus(),
                        settings.scoring().lineBonusMajorCount(),
                        settings.scoring().lineBonusMinor(),
                        variant,
                        generator::generateCardTasks));
    }
}
