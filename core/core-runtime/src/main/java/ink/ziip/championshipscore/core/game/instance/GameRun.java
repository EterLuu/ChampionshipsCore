package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameRunMode;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Identity and completion of one admission, independent of later uses of the same arena. */
public final class GameRun {
    enum Stop {
        NORMAL,
        EMERGENCY,
        ABORT,
        WITHDRAW
    }

    private final SlotLifecycle<?> area;
    volatile GameExecutionContext context;
    final GameSettlement settlement;
    final GamePreparation preparation;
    final RoundClock clock;
    final RoundTasks tasks;
    final RunScores scores = new RunScores();
    Stop stop = Stop.NORMAL;
    boolean nextRound;
    boolean started;
    private final CompletableFuture<RunResult> result = new CompletableFuture<>();
    private volatile CompletableFuture<Boolean> restored = new CompletableFuture<>();
    private GameRun failedResetSlot;

    GameRun(SlotLifecycle<?> area, GameRunMode mode) {
        this.area = area;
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

    public ArenaSlot<?> area() {
        return area.slot();
    }

    public boolean isCurrent() {
        return area.ownsRun(this);
    }

    /** A session with its own warmup clock can signal completion before the opening countdown. */
    public void completedWarmup() {
        if (isCurrent()) preparation.markDedicatedPreparation();
    }

    public boolean hasStarted() {
        return started;
    }

    public Map<UUID, Double> points() {
        return scores.snapshot();
    }

    /** A late subscriber still observes an early preload failure, even after slot reuse. */
    public CompletableFuture<RunResult> result() {
        return result.copy();
    }

    void finish(RunResult outcome) {
        result.complete(outcome);
    }

    /** Completes after participant release and any asynchronous arena restore. */
    public CompletableFuture<Boolean> restoration() {
        return restored.copy();
    }

    void restored(Boolean success, Throwable failure) {
        if (failure != null) restored.completeExceptionally(failure);
        else restored.complete(Boolean.TRUE.equals(success));
    }

    void released(CompletableFuture<Boolean> operation, GameRun idle) {
        operation.whenComplete(
                (success, failure) -> {
                    // A retry may rebuild only the idle slot left by this exact release.
                    if (failure != null || !Boolean.TRUE.equals(success)) failedResetSlot = idle;
                    restored(success, failure);
                });
    }

    /** Keep prior failure notifications intact while the same run retries cleanup. */
    boolean beginRestoreRetry() {
        if (!restored.isCompletedExceptionally()) return false;
        restored = new CompletableFuture<>();
        return true;
    }

    /** The settlement hook already ran. Resume only the original admission's release. */
    CompletableFuture<Boolean> retryRelease() {
        if (isCurrent() && beginRestoreRetry()) area.releaseRun(this);
        return restoration();
    }

    /** On the server thread, interrupt play or the result display, never another admission. */
    public CompletableFuture<Boolean> stopAndRestore(boolean retry) {
        if (retry && failedResetSlot != null) return area.retryReset(failedResetSlot);
        if (!isCurrent() || restored.isDone() && !retry) return restoration();
        if (settlement.releasing()) return retry ? retryRelease() : restoration();
        // A failure/withdrawal publishes its outcome from inside its own cleanup path.
        var outcome = result.getNow(null);
        if (outcome != null && outcome != RunResult.FINISHED && !restored.isDone())
            return restoration();
        return area.abortAndReset();
    }

    public boolean skipIntroduction() {
        return preparation.skipIntroduction();
    }

    public boolean skipCountdown() {
        return preparation.fastForwardCountdown(0)
                || (area.getGameStageEnum()
                                == ink.ziip.championshipscore.spi.game.GameStageEnum.PREPARATION
                        && !preparation.isIntroductionActive()
                        && clock.setRemainingSeconds(0));
    }

    public boolean setRemainingSeconds(int seconds) {
        return clock.setRemainingSeconds(seconds);
    }
}
