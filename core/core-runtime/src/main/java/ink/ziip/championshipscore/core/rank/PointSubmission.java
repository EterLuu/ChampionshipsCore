package ink.ziip.championshipscore.core.rank;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Resolve mutable Bukkit roster data exactly once before passing a batch to the database thread.
 */
public record PointSubmission(
        @NotNull UUID transactionId,
        @NotNull UUID playerId,
        @Nullable ChampionshipTeam rival,
        @NotNull GameTypeEnum game,
        @NotNull String area,
        @NotNull String round,
        double points) {
    static List<PlayerPointEntry> freeze(
            RuntimePlugin plugin, Collection<PointSubmission> rows, GameExecutionContext context) {
        List<PlayerPointEntry> entries = new ArrayList<>();
        String timestamp = LogText.currentTimestamp();
        for (var row : rows) {
            if (!RankStandings.isScoringGame(row.game)) continue;
            if (!context.writesSettlement() || context.scoringRunId() == null)
                throw new IllegalStateException("Missing scoring run");
            var team =
                    context.test()
                            ? plugin.getTeamManager().getTeamByPlayer(row.playerId)
                            : plugin.getTeamManager().getFormalTeamByPlayer(row.playerId);
            if (team == null)
                throw new IllegalStateException("Missing scoring team for " + row.playerId);
            var opponent = row.rival == null ? team : row.rival;
            entries.add(
                    PlayerPointEntry.builder()
                            .transactionId(row.transactionId)
                            .runId(context.scoringRunId())
                            .testRun(context.test())
                            .uuid(row.playerId)
                            .username(plugin.getPlayerManager().getPlayerName(row.playerId))
                            .teamId(team.getId())
                            .team(team.getName())
                            .rivalId(opponent.getId())
                            .rival(opponent.getName())
                            .game(row.game)
                            .area(row.area)
                            .round(row.round)
                            .points(row.points)
                            .time(timestamp)
                            .build());
        }
        return List.copyOf(entries);
    }
}
