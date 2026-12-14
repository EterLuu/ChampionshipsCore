package ink.ziip.championshipscore.core.database.daily;

import ink.ziip.championshipscore.core.daily.entry.DailyMapStatEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAggregateEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAward;
import ink.ziip.championshipscore.core.daily.entry.DailyPkwRecordEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyRecordEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyStatEntry;

import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Database boundary for DAILY statistics and records. */
public interface DailyStatsDao {
    @NotNull
    List<DailyStatEntry> getPlayerStats();

    @NotNull
    List<DailyRecordEntry> getPlayerRecords();

    @NotNull
    List<DailyMapStatEntry> getPlayerMapStats();

    @NotNull
    List<DailyPkwRecordEntry> getPlayerPkwRecords();

    /** Per-player per-map counts and Bingo maxima folded from every stored match result. */
    @NotNull
    List<DailyMatchAggregateEntry> getMatchResultMapAggregates();

    /**
     * Persists each new (match, player) and its dependent rows together. Returns only new awards.
     */
    @NotNull
    List<DailyMatchAward> saveMatch(@NotNull List<DailyMatchAward> awards);

    void saveRecords(@NotNull List<DailyRecordEntry> records);
}
