package ink.ziip.championshipscore.api.game.start;

import ink.ziip.championshipscore.api.game.model.GameRunMode;

import java.util.Objects;
import java.util.UUID;

/** Immutable identity of an admission. Its run mode determines gameplay and settlement policy. */
public record GameExecutionContext(
        GameRunMode runMode,
        UUID ownerSessionId,
        UUID scoringRunId,
        long generation,
        int roundNumber) {
    public GameExecutionContext {
        Objects.requireNonNull(runMode, "runMode");
        if ((ownerSessionId == null) != (scoringRunId == null))
            throw new IllegalArgumentException(
                    "A session and its scoring registration must be bound together");
        if (roundNumber < 1) throw new IllegalArgumentException("round must be positive");
        if (generation < 1) throw new IllegalArgumentException("generation must be positive");
    }

    public static GameExecutionContext forRunMode(GameRunMode mode) {
        return new GameExecutionContext(mode, null, null, 1, 1);
    }

    /** Each launch owns its resources even when the tournament score entry is reused. */
    public static GameExecutionContext formalRun(UUID sessionId, UUID runId, int roundNumber) {
        return new GameExecutionContext(
                GameRunMode.EVENT,
                Objects.requireNonNull(sessionId),
                Objects.requireNonNull(runId),
                1,
                roundNumber);
    }

    public GameExecutionContext testRound(UUID sessionId, long generation, int roundNumber) {
        if (!test()) throw new IllegalStateException("Only test games may bind a test session");
        return new GameExecutionContext(
                runMode, Objects.requireNonNull(sessionId), sessionId, generation, roundNumber);
    }

    public GameFlow flow() {
        return switch (runMode) {
            case EVENT -> GameFlow.FORMAL_EVENT;
            case TEST_EVENT -> GameFlow.TEST_EVENT;
            case GAME, DAILY, TEST -> GameFlow.STANDALONE;
        };
    }

    public SettlementPolicy settlement() {
        return switch (runMode) {
            case GAME -> SettlementPolicy.NORMAL;
            case EVENT -> SettlementPolicy.FORMAL_RANK;
            case DAILY -> SettlementPolicy.DAILY;
            case TEST, TEST_EVENT -> SettlementPolicy.TEST;
        };
    }

    public boolean formalEvent() {
        return flow() == GameFlow.FORMAL_EVENT;
    }

    public boolean test() {
        return settlement() == SettlementPolicy.TEST;
    }

    public boolean writesSettlement() {
        return settlement() == SettlementPolicy.FORMAL_RANK || test();
    }
}
