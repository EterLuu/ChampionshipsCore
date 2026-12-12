package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.protocol.TeamSnapshot;

import java.util.Map;

/** The final event, map, sidebar and title all describe this single decision. */
record WorkerOutcome(BingoResult result, TeamSnapshot winner, String reason) {
    static WorkerOutcome decide(
            BingoResult result,
            Map<Integer, TeamSnapshot> teams,
            Integer wonByRule,
            String reason) {
        Integer winnerId = wonByRule == null ? result.winnerTeamId() : wonByRule;
        return new WorkerOutcome(result, winnerId == null ? null : teams.get(winnerId), reason);
    }

    Map<String, String> attributes() {
        return Map.of(
                "reason", reason,
                "resultHash", result.resultHash(),
                "lastCompletionSeq", Long.toString(result.finalSeq()),
                "teamScores", result.teamScores().toString());
    }
}
