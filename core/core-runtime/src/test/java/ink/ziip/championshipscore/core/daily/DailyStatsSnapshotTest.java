package ink.ziip.championshipscore.core.daily;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.daily.entry.*;
import ink.ziip.championshipscore.core.daily.entry.DailyRecordEntry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.util.*;

class DailyStatsSnapshotTest {
    @Test
    void extraCountersAreFrozenAndAggregatedAcrossMaps() {
        var draft = new DailyStatsTables();
        var player = UUID.randomUUID();
        var game = GameTypeEnum.AceRace;
        Map<String, Long> counters = new HashMap<>(Map.of("boosts", 2L));
        var first =
                new DailyMapStat(
                        1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, LaserShowdownStats.EMPTY, counters);
        counters.put("boosts", 5L);
        counters.put("laps", 3L);
        var second =
                new DailyMapStat(
                        1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, LaserShowdownStats.EMPTY, counters);
        draft.mapStats.put(new DailyStatsTables.MapStatKey(player, game, "a"), first);
        draft.mapStats.put(new DailyStatsTables.MapStatKey(player, game, "b"), second);
        var snapshot = new DailyStatsSnapshot(draft);
        assertEquals(Map.of("boosts", 2L), snapshot.mapStat(player, game, "a").metrics());
        assertEquals(
                Map.of("boosts", 7L, "laps", 3L), snapshot.mapStat(player, game, null).metrics());
    }

    @Test
    void exactMapNamesKeepBoardsSeparateEvenWhenTheirPlaceholderIdsCollide() {
        var draft = new DailyStatsTables();
        var player = UUID.randomUUID();
        var metric = DailyMetric.ACERACE_FASTEST_LAP;
        draft.record(lap(player, "a-b", 2500));
        var first = new DailyStatsSnapshot(draft);
        draft.record(lap(player, "a_b", 1500));
        draft.record(lap(player, "a_b", 1600));
        draft.record(lap(player, "a_b", 1700));
        var both = new DailyStatsSnapshot(draft);
        assertEquals(metric.boardId("a-b"), metric.boardId("a_b"));
        assertEquals(2500, first.leaderboard(metric.boardId("a-b")).getFirst().value());
        assertTrue(both.leaderboard(metric.boardId("a-b")).isEmpty());
        assertEquals(2500, first.leaderboard("acerace_fastest_lap_a_b").getFirst().value());
        assertTrue(both.leaderboard("acerace_fastest_lap_a_b").isEmpty());
        assertEquals(2500, both.leaderboard(metric, "a-b").getFirst().value());
        assertEquals(1500, both.leaderboard(metric, "a_b").getFirst().value());
        assertEquals(List.of(1500D, 1600D, 1700D), both.metricValues(player, null, metric));
        assertEquals(List.of(2500D), first.metricValues(player, null, metric));
        assertEquals(Set.of("a-b", "a_b"), both.recordMaps(GameTypeEnum.AceRace));
        assertThrows(
                UnsupportedOperationException.class, () -> both.leaderboard(metric, null).clear());
        assertThrows(
                UnsupportedOperationException.class,
                () -> both.recordMaps(GameTypeEnum.AceRace).clear());
    }

    @Test
    void crossMapRatesUseTrackedCountsAndTheCorrectMinimumRatherThanAveragingPercentages() {
        var draft = new DailyStatsTables();
        var player = UUID.randomUUID();
        var game = GameTypeEnum.DragonEggCarnival;
        var metric = DailyMetric.DRAGON_FIRST_GATEWAY_RATE;
        draft.mapStats.put(
                new DailyStatsTables.MapStatKey(player, game, "one"),
                new DailyMapStat(100, 11, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0));
        draft.mapStats.put(
                new DailyStatsTables.MapStatKey(player, game, "two"),
                new DailyMapStat(4, 2, 4, 0, 0, 0, 0, 0, 0, 1, 0, 0));
        var snapshot = new DailyStatsSnapshot(draft);
        assertTrue(snapshot.leaderboard(metric, "one").isEmpty());
        assertTrue(snapshot.leaderboard(metric, "two").isEmpty());
        assertEquals(104, snapshot.mapStat(player, game, null).gamesPlayed());
        assertEquals(40D, snapshot.metricValue(player, null, metric));
        assertEquals(40D, snapshot.leaderboard(metric, null).getFirst().value());
        assertEquals(40D, snapshot.leaderboard(metric.boardId(null)).getFirst().value());
    }

    @Test
    void compositeRankingAlwaysUsesTimeFromTheSameAttemptAndReturnsAtMostOneHundredRows() {
        var draft = new DailyStatsTables();
        var best = UUID.randomUUID();
        var type = DailyPkwRecordType.STARS_TIME;
        draft.pkwRecords.put(
                new DailyStatsTables.PkwRecordKey(best, "one", type),
                new DailyStatsTables.PkwRecordValue(70, 2800));
        draft.pkwRecords.put(
                new DailyStatsTables.PkwRecordKey(best, "two", type),
                new DailyStatsTables.PkwRecordValue(50, 900));
        for (int i = 0; i < 200; i++) {
            var id = UUID.randomUUID();
            draft.pkwRecords.put(
                    new DailyStatsTables.PkwRecordKey(id, "one", type),
                    new DailyStatsTables.PkwRecordValue(70, 3000 + i));
        }
        var view = new DailyStatsSnapshot(draft);
        var top = view.leaderboard(DailyMetric.PKW_STARS_TIME, null);
        assertEquals(100, top.size());
        assertEquals(best, top.getFirst().player());
        assertEquals(2800L, top.getFirst().tieDurationMs());
        assertEquals(3098L, top.getLast().tieDurationMs());
    }

    private DailyRecordEntry lap(UUID id, String map, long time) {
        return new DailyRecordEntry(
                id,
                "Runner",
                GameTypeEnum.AceRace,
                map,
                "1",
                "test",
                DailyRecordType.ACERACE_FASTEST_LAP,
                time,
                UUID.randomUUID(),
                id,
                time);
    }
}
