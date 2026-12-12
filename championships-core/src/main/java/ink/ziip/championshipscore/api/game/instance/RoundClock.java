package ink.ziip.championshipscore.api.game.instance;

import ink.ziip.championshipscore.api.game.model.GameStageEnum;

import org.bukkit.scheduler.BukkitTask;

import java.util.function.IntConsumer;

/** One main-thread clock per admission. A phase may replace its own clock inside a callback. */
public final class RoundClock {
    private final BaseGameInstance area;
    private final GameRun run;
    private Tick active;
    private int remaining;

    RoundClock(BaseGameInstance area, GameRun run) {
        this.area = area;
        this.run = run;
    }

    int remaining() {
        return remaining;
    }

    /**
     * Shows the initial value immediately. Returns true only if this timer still owns future ticks.
     */
    public boolean start(int seconds, IntConsumer display, Runnable end) {
        if (!area.ownsRun(run)) return false;
        var phase = area.getGameStageEnum();
        if (phase != GameStageEnum.PROGRESS && phase != GameStageEnum.PREPARATION)
            throw new IllegalStateException("Cannot start a round clock in " + phase);
        cancel();
        remaining = Math.max(0, seconds);
        var request = new Tick(phase, display, end);
        active = request;
        try {
            request.show();
            if (!request.current()) return false;
            var handle = area.scheduler.runTaskTimer(area.plugin, request, 20L, 20L);
            if (!request.current()) {
                handle.cancel();
                return false;
            }
            request.task = handle;
            return true;
        } catch (RuntimeException | Error failure) {
            request.retire();
            throw failure;
        }
    }

    /** Freeze the last value while the game reads it for settlement. */
    public void cancel() {
        if (active != null) active.retire();
    }

    public void reset() {
        cancel();
        remaining = 0;
    }

    private final class Tick implements Runnable {
        final GameStageEnum phase;
        final long generation = area.captureGameGeneration();
        final IntConsumer display;
        final Runnable end;
        BukkitTask task;

        Tick(GameStageEnum phase, IntConsumer display, Runnable end) {
            this.phase = phase;
            this.display = display;
            this.end = end;
        }

        boolean current() {
            return active == this
                    && area.ownsRun(run)
                    && area.getGameStageEnum() == phase
                    && area.captureGameGeneration() == generation;
        }

        void retire() {
            if (active != this) return;
            active = null;
            if (task != null) task.cancel();
        }

        public void run() {
            if (!current()) {
                retire();
                return;
            }
            remaining--;
            show();
        }

        void show() {
            try {
                display.accept(remaining);
            } catch (RuntimeException | Error failure) {
                retire();
                throw failure;
            }
            if (!current()) {
                retire();
            } else if (remaining == 0) {
                retire();
                end.run();
            }
        }
    }
}
