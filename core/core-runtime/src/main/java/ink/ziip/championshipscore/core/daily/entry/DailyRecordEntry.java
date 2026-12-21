package ink.ziip.championshipscore.core.daily.entry;

import ink.ziip.championshipscore.core.daily.stats.DailyRecordType;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Best timed achievement, scoped by game, map revision and DAILY rules revision. */
public record DailyRecordEntry(
        @NotNull UUID uuid,
        @NotNull String username,
        @NotNull GameTypeEnum game,
        @NotNull String map,
        @NotNull String mapRevision,
        @NotNull String rulesHash,
        @NotNull DailyRecordType recordType,
        long durationMs,
        @NotNull UUID matchId,
        @Nullable UUID achievedBy,
        long achievedAt,
        int recordRank) {
    private static final Comparator<DailyRecordEntry> RECORD_ORDER =
            Comparator.comparingLong(DailyRecordEntry::durationMs)
                    .thenComparingLong(DailyRecordEntry::achievedAt)
                    .thenComparing(entry -> entry.matchId().toString());

    /** Ranks attempts in one record scope, collapsing repeated writes of the same match. */
    public static @NotNull List<DailyRecordEntry> podium(
            @NotNull List<DailyRecordEntry> candidates) {
        Map<UUID, DailyRecordEntry> byMatch = new HashMap<>();
        for (DailyRecordEntry candidate : candidates) {
            DailyRecordEntry previous = byMatch.get(candidate.matchId());
            if (previous == null || RECORD_ORDER.compare(candidate, previous) < 0) {
                byMatch.put(candidate.matchId(), candidate);
            }
        }
        List<DailyRecordEntry> sorted =
                byMatch.values().stream().sorted(RECORD_ORDER).limit(3).toList();
        List<DailyRecordEntry> ranked = new ArrayList<>(sorted.size());
        for (int index = 0; index < sorted.size(); index++)
            ranked.add(sorted.get(index).withRank(index + 1));
        return List.copyOf(ranked);
    }

    /**
     * Compatibility constructor for callers which only describe a newly achieved result. The DAO
     * recalculates the rank when it persists the candidate alongside the existing top three.
     */
    public DailyRecordEntry(
            @NotNull UUID uuid,
            @NotNull String username,
            @NotNull GameTypeEnum game,
            @NotNull String map,
            @NotNull String mapRevision,
            @NotNull String rulesHash,
            @NotNull DailyRecordType recordType,
            long durationMs,
            @NotNull UUID matchId,
            @Nullable UUID achievedBy,
            long achievedAt) {
        this(
                uuid,
                username,
                game,
                map,
                mapRevision,
                rulesHash,
                recordType,
                durationMs,
                matchId,
                achievedBy,
                achievedAt,
                1);
    }

    /** Returns this record with the rank assigned by the top-three sorter. */
    public @NotNull DailyRecordEntry withRank(int rank) {
        return new DailyRecordEntry(
                uuid,
                username,
                game,
                map,
                mapRevision,
                rulesHash,
                recordType,
                durationMs,
                matchId,
                achievedBy,
                achievedAt,
                rank);
    }

    /** Short alias used by presentation code which treats this as a podium position. */
    public int rank() {
        return recordRank;
    }
}
