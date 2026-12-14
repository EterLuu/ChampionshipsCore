package ink.ziip.championshipscore.api.game.instance;

import ink.ziip.championshipscore.api.game.model.GameStageEnum;

import org.bukkit.scheduler.BukkitTask;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Main-thread tasks for a single phase, retired together on a phase change or admission
 * invalidation.
 */
public final class RoundTasks {
    /** Cancel an individual operation that finishes before its phase. */
    @FunctionalInterface
    public interface Handle {
        void cancel();
    }

    private final GameRun owner;
    private final BaseGameInstance area;
    private final Set<Entry> pending = new HashSet<>();

    RoundTasks(BaseGameInstance area, GameRun owner) {
        this.area = area;
        this.owner = owner;
    }

    public Handle later(GameStageEnum phase, long delay, Runnable action) {
        return schedule(phase, delay, 0L, action);
    }

    public Handle repeat(GameStageEnum phase, long delay, long period, Runnable action) {
        if (period < 1L) throw new IllegalArgumentException("Expected a positive tick interval");
        return schedule(phase, delay, period, action);
    }

    private Handle schedule(GameStageEnum phase, long delay, long period, Runnable action) {
        if (!area.ownsRun(owner) || area.getGameStageEnum() != phase) return () -> {};
        Entry request = new Entry(phase, action, period > 0);
        pending.add(request);
        try {
            var task =
                    period > 0
                            ? area.scheduler.runTaskTimer(area.plugin, request, delay, period)
                            : area.scheduler.runTaskLater(area.plugin, request, delay);
            if (request.current()) request.handle = task;
            else task.cancel();
            return request;
        } catch (RuntimeException | Error error) {
            request.cancel();
            throw error;
        }
    }

    void clear() {
        for (var entry : List.copyOf(pending)) entry.cancel();
    }

    private final class Entry implements Runnable, Handle {
        private final GameStageEnum phase;
        private final long generation = area.captureGameGeneration();
        private final Runnable action;
        private final boolean repeats;
        private BukkitTask handle;

        Entry(GameStageEnum phase, Runnable action, boolean repeats) {
            this.phase = phase;
            this.action = action;
            this.repeats = repeats;
        }

        boolean current() {
            return pending.contains(this)
                    && area.ownsRun(owner)
                    && area.captureGameGeneration() == generation
                    && area.getGameStageEnum() == phase;
        }

        @Override
        public void cancel() {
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
