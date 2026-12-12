package ink.ziip.championshipscore.bingo.engine;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

public record BingoResult(
        long finalSeq,
        boolean boardFullyClaimed,
        Map<Integer, Integer> teamScores,
        Map<Integer, Integer> completedCells,
        Map<Integer, Long> lastCompletionTicks,
        Integer ruleWinnerTeamId,
        String resultHash) {
    public BingoResult {
        teamScores = Map.copyOf(teamScores);
        completedCells = Map.copyOf(completedCells);
        lastCompletionTicks = Map.copyOf(lastCompletionTicks);
        if (ruleWinnerTeamId != null && !teamScores.containsKey(ruleWinnerTeamId))
            throw new IllegalArgumentException("Rule winner is not a scoring team");
        if (resultHash == null || resultHash.isBlank()) {
            throw new IllegalArgumentException("resultHash must not be blank");
        }
    }

    /** An achieved objective wins first. Remaining ties use score, completion tick and team ID. */
    public List<Integer> rankedTeamIds() {
        return teamScores.keySet().stream()
                .sorted(
                        Comparator.comparing((Integer id) -> !id.equals(ruleWinnerTeamId))
                                .thenComparingInt(id -> -teamScores.get(id))
                                .thenComparingLong(
                                        teamId ->
                                                lastCompletionTicks.getOrDefault(
                                                        teamId, Long.MAX_VALUE))
                                .thenComparingInt(Integer::intValue))
                .toList();
    }

    /** Winner under Local Bingo semantics; no team wins if every score is zero. */
    public Integer winnerTeamId() {
        if (ruleWinnerTeamId != null) return ruleWinnerTeamId;
        return rankedTeamIds().stream()
                .filter(teamId -> teamScores.getOrDefault(teamId, 0) > 0)
                .findFirst()
                .orElse(null);
    }
}
