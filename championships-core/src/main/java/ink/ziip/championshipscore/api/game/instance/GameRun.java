package ink.ziip.championshipscore.api.game.instance;

import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.start.GameExecutionContext;

import java.util.Objects;
import java.util.function.Consumer;

/** One admission. The slot may already be serving a different run when a restore completes. */
final class GameRun {
    enum Phase {
        ACTIVE,
        SETTLING,
        JOURNALING,
        DISPLAYING,
        RELEASING
    }

    enum Stop {
        NORMAL,
        EMERGENCY,
        ABORT,
        WITHDRAW
    }

    volatile GameExecutionContext context;
    Phase phase = Phase.ACTIVE;
    Stop stop = Stop.NORMAL;
    boolean nextRound;
    private Consumer<RunResult> observer;
    private RunResult result;

    GameRun(GameRunMode mode) {
        context = GameExecutionContext.forRunMode(mode);
    }

    boolean pending() {
        return phase == Phase.SETTLING || phase == Phase.JOURNALING || phase == Phase.DISPLAYING;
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
