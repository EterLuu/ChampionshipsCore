package ink.ziip.championshipscore.games.frosthunter.mechanics;

import java.util.List;

/** Tick-driven, square border. Sample once per hunt tick with the game clock and living count. */
public final class BorderTimeline {
    public record Stage(
            double size,
            int triggerTeams,
            int triggerRemaining,
            int delaySeconds,
            int durationSeconds,
            int notBeforeRemaining) {
        public Stage {
            if (!Double.isFinite(size)
                    || size < 1
                    || triggerTeams < 0
                    || triggerTeams > 16
                    || triggerRemaining < 0
                    || (triggerTeams == 0 && triggerRemaining == 0)
                    || delaySeconds < 0
                    || durationSeconds <= 0
                    || notBeforeRemaining < 0) throw new IllegalArgumentException("border.stages");
        }

        boolean triggered(int remaining, int teams) {
            return (triggerRemaining > 0 && remaining <= triggerRemaining)
                    || (triggerTeams > 0 && teams <= triggerTeams);
        }
    }

    public enum State {
        IDLE,
        WARNING,
        SHRINKING
    }

    public record Frame(State state, double size, double target, long ticksLeft) {}

    private final List<Stage> stages;
    private int next;
    private double size;
    private long lastTick = -1;
    private long warningEnd = -1;
    private Motion motion;
    private boolean overtime;

    private record Motion(double from, double to, long start, long end) {
        double at(long tick) {
            if (tick >= end) return to;
            return from + (to - from) * (tick - start) / (end - start);
        }
    }

    public BorderTimeline(double initialSize, List<Stage> stages) {
        if (!Double.isFinite(initialSize) || initialSize < 1)
            throw new IllegalArgumentException("border.initial-size");
        this.size = initialSize;
        this.stages = List.copyOf(stages);
    }

    private void advance(long tick) {
        if (tick < 0 || tick < lastTick) throw new IllegalArgumentException("tick");
        lastTick = tick;
        if (motion != null) {
            size = motion.at(tick);
            if (tick >= motion.end) motion = null;
        }
    }

    public Frame update(long tick, int remaining, int aliveTeams) {
        advance(tick);
        if (motion != null) return moving(tick);
        while (!overtime && next < stages.size()) {
            Stage stage = stages.get(next);
            if (stage.size >= size) {
                next++;
                continue;
            }
            if (warningEnd < 0) {
                if (!stage.triggered(remaining, aliveTeams)) break;
                warningEnd = tick + 20L * stage.delaySeconds;
            }
            // A trigger stays latched even when the delay expires before the clock permits motion.
            long hold =
                    stage.notBeforeRemaining > 0 ? 20L * (remaining - stage.notBeforeRemaining) : 0;
            long wait = Math.max(hold, warningEnd - tick);
            if (wait > 0) return new Frame(State.WARNING, size, stage.size, wait);
            next++;
            warningEnd = -1;
            motion = new Motion(size, stage.size, tick, tick + 20L * stage.durationSeconds);
            return moving(tick);
        }
        return new Frame(State.IDLE, size, size, 0);
    }

    public Frame overtime(long tick, double inset, int seconds) {
        if (!Double.isFinite(inset) || inset < 0 || seconds <= 0)
            throw new IllegalArgumentException("overtime");
        advance(tick);
        if (!overtime) {
            overtime = true;
            double target = Math.max(1, size - 2 * inset);
            motion = target < size ? new Motion(size, target, tick, tick + 20L * seconds) : null;
        }
        return update(tick, 0, 0);
    }

    private Frame moving(long tick) {
        return new Frame(State.SHRINKING, size, motion.to, motion.end - tick);
    }

    /** Positive inside, zero at the edge and negative outside. */
    public static double distance(double x, double z, double centerX, double centerZ, double size) {
        return size / 2 - Math.max(Math.abs(x - centerX), Math.abs(z - centerZ));
    }
}
