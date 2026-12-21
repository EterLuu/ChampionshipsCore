package ink.ziip.championshipscore.core.daily.stats;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DailyMapStatTest {
    @Test
    void mapStatsKeepPeaksAndSumCountersLikeTheSqlUpsert() {
        var first = new DailyMapStat(1, 1, 1, 18, 2, 5, 210.5, 1, 0, 0, 32, 1);
        var second = new DailyMapStat(1, 0, 1, 22, 1, 3, 180.25, 0, 1, 1, 27, 0);
        assertEquals(
                new DailyMapStat(2, 1, 2, 22, 2, 5, 210.5, 1, 1, 1, 32, 1), first.merge(second));
    }
}
