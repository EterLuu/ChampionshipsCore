package ink.ziip.championshipscore.api.game.instance;

import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.start.GameExecutionContext;

import java.util.Objects;
import java.util.function.Consumer;

/** One admission. The slot may already be serving a different run when a restore completes. */
final class GameRun {
    enum Stop {
        NORMAL,
        EMERGENCY,
        ABORT,
        WITHDRAW
    }

    volatile GameExecutionContext context;
    final GameSettlement settlement;
    final GamePreparation preparation;
    final RoundClock clock;
    final RoundTasks tasks;
    final RunScores scores = new RunScores();
    Stop stop = Stop.NORMAL;
    boolean nextRound;
    private Consumer<RunResult> observer;
    private RunResult result;

    GameRun(BaseGameInstance area, GameRunMode mode) {
        preparation = new GamePreparation(area, this);
        clock = new RoundClock(area, this);
        tasks = new RoundTasks(area, this);
        settlement = new GameSettlement(area, this);
        context = GameExecutionContext.forRunMode(mode);
    }

    void retire() {
        cancelPhase();
        preparation.cancelIntroduction();
        preparation.cancelCountdown();
    }

    void cancelPhase() {
        clock.cancel();
        tasks.clear();
    }

    void observe(Consumer<RunResult> listener) {
        if (observer != null || result != null)
            throw new IllegalStateException("Run already observed or complete");
        observer = Objects.requireNonNull(listener);
    }

    boolean succeeded() {
        return result == RunResult.FINISHED;
    }

    boolean finish(RunResult outcome) {
        if (result != null) return false;
        result = outcome;
        var notify = observer;
        observer = null;
        if (notify == null) return false;
        notify.accept(outcome);
        return true;
    }
}
