package ink.ziip.championshipscore.core.daily.stats;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DailyStatSnapshotTest {
    @Test
    void statsAccumulateProgressAndKeepTheLargestSingleMatchCount() {
        var snapshot = DailyStatSnapshot.EMPTY.add(true, 3, 25).add(false, 1, 14);
        assertEquals(new DailyStatSnapshot(2, 1, 4, 39, 25), snapshot);
    }
}
