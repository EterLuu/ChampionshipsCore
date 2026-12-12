package ink.ziip.championshipscore.api.game.instance;

import ink.ziip.championshipscore.api.game.model.GameStageEnum;

import org.bukkit.scheduler.BukkitTask;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Main-thread gameplay tasks, retired together on a phase change or admission invalidation. */
final class RoundTasks {
    private final GameRun owner;
    private final BaseGameInstance area;
    private final Set<Entry> pending = new HashSet<>();

    RoundTasks(BaseGameInstance area, GameRun owner) {
        this.area = area;
        this.owner = owner;
    }

    void schedule(long delay, long period, Runnable action) {
        if (!area.ownsRun(owner) || area.getGameStageEnum() != GameStageEnum.PROGRESS) return;
        Entry request = new Entry(action, period > 0);
        pending.add(request);
        try {
            var task =
                    period > 0
                            ? area.scheduler.runTaskTimer(area.plugin, request, delay, period)
                            : area.scheduler.runTaskLater(area.plugin, request, delay);
            if (request.current()) request.handle = task;
            else task.cancel();
        } catch (RuntimeException | Error error) {
            request.cancel();
            throw error;
        }
    }

    void clear() {
        for (var entry : List.copyOf(pending)) entry.cancel();
    }

    private final class Entry implements Runnable {
        private final long generation = area.captureGameGeneration();
        private final Runnable action;
        private final boolean repeats;
        private BukkitTask handle;

        Entry(Runnable action, boolean repeats) {
            this.action = action;
            this.repeats = repeats;
        }

        boolean current() {
            return pending.contains(this)
                    && area.ownsRun(owner)
                    && area.captureGameGeneration() == generation
                    && area.getGameStageEnum() == GameStageEnum.PROGRESS;
        }

        void cancel() {
            if (pending.remove(this) && handle != null) handle.cancel();
        }

        public void run() {
            if (!current()) {
                cancel();
                return;
            }
            if (!repeats) pending.remove(this);
            try {
                action.run();
            } catch (RuntimeException | Error error) {
                cancel();
                throw error;
            }
        }
    }
}
