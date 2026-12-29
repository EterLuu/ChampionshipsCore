package ink.ziip.championshipscore.games.frosthunter.mechanics;

/** One continuous exposure clock per player. Switching sources resets the clock. */
public final class ColdExposure {
    public enum Source {
        NONE,
        BORDER,
        UPPER_FLOOR
    }

    public enum Action {
        NONE,
        FREEZE,
        ELIMINATE
    }

    public record Reading(Source source, double progress, Action action) {}

    private final long borderTicks;
    private final long floorTicks;
    private Source source = Source.NONE;
    private long start;
    private long lastTick = -1;

    public ColdExposure(int borderSeconds, int upperFloorSeconds) {
        if (borderSeconds <= 0 || upperFloorSeconds <= 0)
            throw new IllegalArgumentException("cold duration");
        borderTicks = borderSeconds * 20L;
        floorTicks = upperFloorSeconds * 20L;
    }

    /** A freeze ends both exposures, even if a rescue happens in the very same tick. */
    public void reset() {
        source = Source.NONE;
    }

    public Reading update(long tick, double edgeDistance, boolean upperFloor, boolean frozen) {
        if (frozen) reset();
        return update(tick, frozen ? 0 : edgeDistance, !frozen && upperFloor);
    }

    public Reading update(long tick, double edgeDistance, boolean upperFloor) {
        if (tick < 0 || tick < lastTick) throw new IllegalArgumentException("tick");
        lastTick = tick;
        Source current =
                edgeDistance < 0 ? Source.BORDER : upperFloor ? Source.UPPER_FLOOR : Source.NONE;
        if (current != source) {
            source = current;
            start = tick;
        }
        if (current == Source.NONE) return new Reading(current, 0, Action.NONE);
        long duration = current == Source.BORDER ? borderTicks : floorTicks;
        long elapsed = tick - start;
        if (elapsed < duration)
            return new Reading(current, (double) elapsed / duration, Action.NONE);
        start = tick;
        return new Reading(current, 1, current == Source.BORDER ? Action.ELIMINATE : Action.FREEZE);
    }
}
