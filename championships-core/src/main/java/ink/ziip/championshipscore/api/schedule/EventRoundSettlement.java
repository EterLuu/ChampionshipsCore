package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.instance.GameRun;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;

import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** The result window owns the exact runs until every arena has finished restoring. */
final class EventRoundSettlement {
    private record FinishedRun(GameRun run, long generation) {
        FinishedRun(BaseGameInstance area) {
            this(area.currentRun(), area.captureGameGeneration());
        }

        boolean isCurrent() {
            return run.isCurrent()
                    && run.area().captureGameGeneration() == generation
                    && run.area().getGameStageEnum() == GameStageEnum.END
                    && run.area().isPostGamePending();
        }
    }

    private final List<FinishedRun> runs;
    private BukkitTask task;
    private boolean closed;

    EventRoundSettlement(List<BaseGameInstance> instances) {
        runs = instances.stream().map(FinishedRun::new).toList();
    }

    void attach(BukkitTask task) {
        this.task = task;
        if (closed) task.cancel();
    }

    void cancel() {
        closed = true;
        if (task != null) task.cancel();
    }

    CompletableFuture<Boolean> release(boolean nextRound) {
        if (closed) return CompletableFuture.completedFuture(false);
        closed = true;
        boolean intact = runs.stream().allMatch(FinishedRun::isCurrent);
        var restores = new ArrayList<CompletableFuture<Boolean>>();
        for (FinishedRun finished : runs) {
            if (!finished.isCurrent()) {
                intact = false;
                continue;
            }
            GameRun run = finished.run();
            try {
                run.area().completePostGame(nextRound && intact);
                var restore = run.restoration();
                restores.add(restore);
                if (restore.isCompletedExceptionally()
                        || restore.isDone() && !Boolean.TRUE.equals(restore.getNow(false)))
                    intact = false;
            } catch (RuntimeException error) {
                intact = false;
                restores.add(CompletableFuture.failedFuture(error));
            }
        }
        boolean allReleased = intact;
        return CompletableFuture.allOf(restores.toArray(CompletableFuture[]::new))
                .thenApply(
                        ignored ->
                                allReleased && restores.stream().allMatch(CompletableFuture::join));
    }
}
