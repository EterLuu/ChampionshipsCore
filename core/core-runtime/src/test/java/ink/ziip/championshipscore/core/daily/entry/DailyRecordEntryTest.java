package ink.ziip.championshipscore.core.daily.entry;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.core.daily.stats.DailyRecordType;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

class DailyRecordEntryTest {
    @Test
    void personalTimedRecordsKeepThreeBestAttemptsAndAssignRanks() {
        UUID player = UUID.randomUUID();
        List<DailyRecordEntry> attempts =
                List.of(
                        attempt(player, 90_000, UUID.randomUUID()),
                        attempt(player, 70_000, UUID.randomUUID()),
                        attempt(player, 80_000, UUID.randomUUID()),
                        attempt(player, 60_000, UUID.randomUUID()),
                        attempt(player, 50_000, UUID.randomUUID()));

        List<DailyRecordEntry> top = DailyRecordEntry.podium(attempts);

        assertEquals(
                List.of(50_000L, 60_000L, 70_000L),
                top.stream().map(DailyRecordEntry::durationMs).toList());
        assertEquals(List.of(1, 2, 3), top.stream().map(DailyRecordEntry::recordRank).toList());
    }

    @Test
    void keepsBestAttemptForEachMatchAndBreaksExactTiesByTextualUuid() {
        UUID player = UUID.randomUUID();
        UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID high = UUID.fromString("80000000-0000-0000-0000-000000000001");
        var podium =
                DailyRecordEntry.podium(
                        List.of(
                                attempt(player, 3_000, low),
                                attempt(player, 1_000, high),
                                attempt(player, 1_000, low),
                                attempt(player, 2_000, high)));
        assertEquals(List.of(low, high), podium.stream().map(DailyRecordEntry::matchId).toList());
        assertEquals(
                List.of(1_000L, 1_000L),
                podium.stream().map(DailyRecordEntry::durationMs).toList());
    }

    private static DailyRecordEntry attempt(UUID player, long duration, UUID match) {
        return new DailyRecordEntry(
                player,
                "player",
                GameTypeEnum.AceRace,
                "map",
                "1",
                "daily-v1",
                DailyRecordType.ACERACE_FASTEST_LAP,
                duration,
                match,
                player,
                duration);
    }
}
