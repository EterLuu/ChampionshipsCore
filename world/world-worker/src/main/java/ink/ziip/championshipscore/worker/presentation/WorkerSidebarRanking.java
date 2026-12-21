package ink.ziip.championshipscore.worker.presentation;

import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.shared.presentation.RankingWindow;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Selects the stable per-viewer ranking rows used by the Folia sidebar. */
final class WorkerSidebarRanking {
    static final int LEADER_LIMIT = 8;

    private WorkerSidebarRanking() {}

    static List<Entry> select(
            BingoResult result, Map<Integer, TeamSnapshot> teams, Integer viewerTeamId) {
        return select(result, teams, viewerTeamId, LEADER_LIMIT);
    }

    static List<Entry> select(
            BingoResult result,
            Map<Integer, TeamSnapshot> teams,
            Integer viewerTeamId,
            int leaderLimit) {
        return mapEntries(
                result,
                teams,
                viewerTeamId,
                RankingWindow.select(rankedIds(result, teams), viewerTeamId, leaderLimit));
    }

    static List<Entry> selectBounded(
            BingoResult result,
            Map<Integer, TeamSnapshot> teams,
            Integer viewerTeamId,
            int maxRows) {
        return mapEntries(
                result,
                teams,
                viewerTeamId,
                RankingWindow.selectBounded(rankedIds(result, teams), viewerTeamId, maxRows));
    }

    private static List<Integer> rankedIds(BingoResult result, Map<Integer, TeamSnapshot> teams) {
        return result.rankedTeamIds().stream().filter(teams::containsKey).toList();
    }

    private static List<Entry> mapEntries(
            BingoResult result,
            Map<Integer, TeamSnapshot> teams,
            Integer viewerTeamId,
            List<Integer> visible) {
        List<Integer> ranked = rankedIds(result, teams);
        List<Entry> selected = new ArrayList<>(visible.size());
        for (int teamId : visible) {
            selected.add(
                    new Entry(
                            teams.get(teamId),
                            ranked.indexOf(teamId) + 1,
                            java.util.Objects.equals(teamId, viewerTeamId)));
        }
        return List.copyOf(selected);
    }

    record Entry(TeamSnapshot team, int rank, boolean viewerTeam) {}
}
