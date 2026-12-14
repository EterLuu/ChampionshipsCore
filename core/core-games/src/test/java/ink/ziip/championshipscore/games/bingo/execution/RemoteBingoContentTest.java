package ink.ziip.championshipscore.games.bingo.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.games.bingo.task.pool.*;
import ink.ziip.championshipscore.games.bingo.task.pool.Difficulty;
import ink.ziip.championshipscore.games.bingo.task.pool.Dimension;
import ink.ziip.championshipscore.games.bingo.task.pool.PoolEntrySpec;
import ink.ziip.championshipscore.games.bingo.task.pool.TaskPoolSpec;

import org.junit.jupiter.api.Test;

import java.util.List;

class RemoteBingoContentTest {
    @Test
    void retainsSupportedExpandedObjectivesAndFiltersUnknownContentBeforeSampling() {
        PoolEntrySpec oldBed = entry(PoolEntrySpec.Kind.ITEM, "RED_BED");
        PoolEntrySpec oldStatistic = entry(PoolEntrySpec.Kind.STAT, "SLEEP_IN_BED");
        TaskPoolSpec source =
                new TaskPoolSpec(
                        List.of(
                                oldBed,
                                entry(PoolEntrySpec.Kind.ITEM, "STRAW_BED"),
                                oldStatistic,
                                entry(PoolEntrySpec.Kind.STAT, "SLEEP_IN_STRAW_BED"),
                                entry(PoolEntrySpec.Kind.CRAFT, "POPLAR_PLANKS"),
                                entry(PoolEntrySpec.Kind.ADVANCEMENT, "adventure/future_objective"),
                                PoolEntrySpec.allOf(
                                        List.of("RED_BED", "STRAW_BED"),
                                        "RED_BED",
                                        "beds",
                                        1,
                                        Difficulty.MEDIUM,
                                        Dimension.OVERWORLD,
                                        "beds")));
        assertEquals(
                List.of(
                        source.entries().get(0),
                        source.entries().get(1),
                        source.entries().get(2),
                        source.entries().get(3),
                        source.entries().get(4),
                        source.entries().get(6)),
                RemoteBingoContent.filter(source).entries());
        assertEquals(7, source.entries().size());
    }

    @Test
    void retainsEverySupportedMemberOfExpandedAnyCollections() {
        PoolEntrySpec source =
                PoolEntrySpec.oneOf(
                        List.of("RED_BED", "STRAW_BED", "UNKNOWN_MATERIAL"),
                        "RED_BED",
                        "beds",
                        1,
                        Difficulty.MEDIUM,
                        Dimension.OVERWORLD,
                        "beds");
        PoolEntrySpec expected =
                PoolEntrySpec.oneOf(
                        List.of("RED_BED", "STRAW_BED"),
                        "RED_BED",
                        "beds",
                        1,
                        Difficulty.MEDIUM,
                        Dimension.OVERWORLD,
                        "beds");
        assertEquals(
                List.of(expected),
                RemoteBingoContent.filter(new TaskPoolSpec(List.of(source))).entries());
    }

    @Test
    void filtersUnroutableEventCountsBeforeSampling() {
        var valid = entry(PoolEntrySpec.Kind.EVENT, "eat:COOKIE");
        var invalid =
                new PoolEntrySpec(
                        PoolEntrySpec.Kind.EVENT,
                        "eat:COOKIE",
                        2,
                        Difficulty.MEDIUM,
                        Dimension.OVERWORLD,
                        null);
        var pool =
                new TaskPoolSpec(List.of(valid, invalid, entry(PoolEntrySpec.Kind.EVENT, "typo:")));
        assertEquals(List.of(valid), RemoteBingoContent.filter(pool).entries());
    }

    private static PoolEntrySpec entry(PoolEntrySpec.Kind kind, String key) {
        return new PoolEntrySpec(kind, key, 1, Difficulty.MEDIUM, Dimension.OVERWORLD, null);
    }
}
