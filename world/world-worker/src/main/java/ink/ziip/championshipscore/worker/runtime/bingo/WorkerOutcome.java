package ink.ziip.championshipscore.worker.runtime.bingo;

import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;

import java.util.Map;

/** The final event, map, sidebar and title all describe this single decision. */
public record WorkerOutcome(BingoResult result, TeamSnapshot winner, String reason) {
    public static WorkerOutcome decide(
            BingoResult result, Map<Integer, TeamSnapshot> teams, String reason) {
        Integer winnerId = result.winnerTeamId();
        return new WorkerOutcome(result, winnerId == null ? null : teams.get(winnerId), reason);
    }

    public Map<String, String> attributes() {
        return Map.of(
                "reason", reason,
                "resultHash", result.resultHash(),
                "lastCompletionSeq", Long.toString(result.finalSeq()),
                "teamScores", result.teamScores().toString());
    }
}
