package ink.ziip.championshipscore.core.rank;

import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Results of the current formal event: the scoring games actually started, every current team, and
 * every player who has at least one valid score row (including 0-point participation rows).
 */
public record ChampionshipArchiveSnapshot(
        @NotNull List<ArchiveGame> games,
        @NotNull List<TeamScore> teams,
        @NotNull List<PlayerScore> players) {
    /** A started scoring game with its contiguous 1-based play order. */
    public record ArchiveGame(@NotNull String gameKey, int sortOrder) {}

    public record GameScore(
            @NotNull String gameKey,
            @NotNull String gameLabel,
            @NotNull String gameEnglishName,
            int sortOrder,
            double score) {}

    public record TeamScore(
            @NotNull String name,
            int rank,
            double totalScore,
            @NotNull List<GameScore> gameScores) {}

    public record PlayerScore(
            @NotNull String name,
            @NotNull String uuid,
            @NotNull String teamName,
            double totalScore,
            boolean isSubstitute,
            @NotNull List<GameScore> gameScores) {}
}
