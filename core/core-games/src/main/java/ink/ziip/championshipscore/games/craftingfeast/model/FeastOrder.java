package ink.ziip.championshipscore.games.craftingfeast.model;

/** One reserved table, from entry to departure. Only seated customers accept a dish. */
public final class FeastOrder {
    public enum Phase {
        ENTERING,
        ORDERING,
        SEATING,
        WAITING,
        LEAVING,
        FINISHED
    }

    private final String recipe;
    private final int patience;
    private Phase phase = Phase.ENTERING;
    private int remaining;
    private int orderingTicks;

    public static final int ORDERING_TICKS = 8 * 20;
    public static final int MAX_STREAK_STEPS = 10;

    /**
     * Percentage of {@code basePoints} added per consecutive completed order (in half-percent
     * units: 5 means 2.5% per step, reaching +25% at {@link #MAX_STREAK_STEPS}).
     */
    private static final int STREAK_HALF_PERCENT_PER_STEP = 5;

    public FeastOrder(String recipe, int patience) {
        if (recipe == null || recipe.isBlank() || patience < 1)
            throw new IllegalArgumentException("Invalid order");
        this.recipe = recipe;
        this.patience = patience;
        remaining = patience;
    }

    public String recipe() {
        return recipe;
    }

    public Phase phase() {
        return phase;
    }

    public int remaining() {
        return remaining;
    }

    public int patience() {
        return patience;
    }

    /** A player taking the order at the counter skips the rest of the ordering pause. */
    public boolean takeOrder() {
        if (phase != Phase.ORDERING || orderingTicks == 0) return false;
        orderingTicks = 0;
        return true;
    }

    public void seat() {
        if (phase == Phase.SEATING) phase = Phase.WAITING;
    }

    public void reachCounter() {
        if (phase == Phase.ENTERING) {
            phase = Phase.ORDERING;
            orderingTicks = ORDERING_TICKS;
        }
    }

    public int orderingSeconds() {
        return (orderingTicks + 19) / 20;
    }

    /** Uses the area's movement clock, so arriving between second boundaries still waits 8s. */
    public boolean advanceOrdering(int ticks) {
        if (ticks < 0) throw new IllegalArgumentException("Negative elapsed ticks");
        if (phase != Phase.ORDERING) return false;
        orderingTicks = Math.max(0, orderingTicks - ticks);
        if (orderingTicks != 0) return false;
        phase = Phase.SEATING;
        return true;
    }

    public boolean tick() {
        if (phase != Phase.WAITING) return false;
        if (--remaining > 0) return false;
        phase = Phase.LEAVING;
        return true;
    }

    /**
     * Returns -1 without mutation for wrong, expired, moving or already served orders. The tip
     * follows remaining patience and is scaled by the restaurant's reputation percentage; the
     * streak bonus scales with {@code basePoints} (+2.5% per consecutive order, capped at +25%).
     */
    public int serve(String dish, int basePoints, int maximumTip, int streak, int tipPercent) {
        if (phase != Phase.WAITING || !recipe.equals(dish)) return -1;
        if (tipPercent < 0) throw new IllegalArgumentException("Negative tip percentage");
        phase = Phase.LEAVING;
        int steps = Math.min(MAX_STREAK_STEPS, Math.max(0, streak));
        int streakBonus = basePoints * steps * STREAK_HALF_PERCENT_PER_STEP / 200;
        return basePoints + maximumTip * remaining * tipPercent / (patience * 100) + streakBonus;
    }

    public void leave() {
        if (phase != Phase.FINISHED) phase = Phase.LEAVING;
    }

    public void finish() {
        phase = Phase.FINISHED;
    }
}
