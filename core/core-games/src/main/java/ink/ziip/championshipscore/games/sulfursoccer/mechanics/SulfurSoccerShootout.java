package ink.ziip.championshipscore.games.sulfursoccer.mechanics;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.sulfursoccer.model.SulfurSoccerSide;

import java.util.List;
import java.util.UUID;

/** Alternating attempts, with each roster rotating through both shooting and keeping. */
public final class SulfurSoccerShootout {
    private final int attemptsPerSide;
    static final int PREPARATION_TICKS = 3 * 20;
    static final int AIM_TICKS = 15 * 20;
    static final int FLIGHT_TICKS = 8 * 20;
    private final List<UUID> right;
    private final List<UUID> left;
    private int completed;
    private int rightGoals;
    private int leftGoals;
    private int elapsed;
    private int flightTicks;
    private boolean struck;
    private SulfurSoccerSide winner;

    public SulfurSoccerShootout(List<UUID> right, List<UUID> left) {
        this(right, left, GamesConfig.defaults().sulfurSoccer().rules().shootoutAttempts());
    }

    public SulfurSoccerShootout(List<UUID> right, List<UUID> left, int attemptsPerSide) {
        this.attemptsPerSide = attemptsPerSide;
        if (right == null
                || left == null
                || right.isEmpty()
                || left.isEmpty()
                || right.size() > 4
                || left.size() > 4)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.SulfurSoccer.shootout.invalid-team-size"));
        this.right = List.copyOf(right);
        this.left = List.copyOf(left);
    }

    public SulfurSoccerSide shootingSide() {
        return completed % 2 == 0 ? SulfurSoccerSide.RIGHT : SulfurSoccerSide.LEFT;
    }

    private List<UUID> roster(SulfurSoccerSide side) {
        return side == SulfurSoccerSide.RIGHT ? right : left;
    }

    public UUID shooter() {
        return player(shootingSide());
    }

    public UUID keeper() {
        return player(shootingSide().opposite());
    }

    private UUID player(SulfurSoccerSide side) {
        List<UUID> players = roster(side);
        return players.get((completed / 2) % players.size());
    }

    public int round() {
        return completed / 2 + 1;
    }

    int attempts(SulfurSoccerSide side) {
        return (completed + (side == SulfurSoccerSide.RIGHT ? 1 : 0)) / 2;
    }

    public int goals(SulfurSoccerSide side) {
        return side == SulfurSoccerSide.RIGHT ? rightGoals : leftGoals;
    }

    public SulfurSoccerSide winner() {
        return winner;
    }

    public boolean preparing() {
        return elapsed < PREPARATION_TICKS;
    }

    public boolean struck() {
        return struck;
    }

    public boolean canStrike(UUID player) {
        return winner == null
                && !preparing()
                && elapsed < PREPARATION_TICKS + AIM_TICKS
                && !struck
                && shooter().equals(player);
    }

    public boolean strike(UUID player) {
        if (!canStrike(player)) return false;
        struck = true;
        return true;
    }

    /** Returns true when an unattempted shot or a ball still in flight runs out of time. */
    public boolean tick() {
        if (winner != null) return false;
        elapsed++;
        if (struck) return ++flightTicks >= FLIGHT_TICKS;
        return elapsed >= PREPARATION_TICKS + AIM_TICKS;
    }

    public int secondsRemaining() {
        int ticks =
                preparing()
                        ? PREPARATION_TICKS - elapsed
                        : struck
                                ? FLIGHT_TICKS - flightTicks
                                : PREPARATION_TICKS + AIM_TICKS - elapsed;
        return (Math.max(0, ticks) + 19) / 20;
    }

    public int phaseDurationSeconds() {
        int ticks = preparing() ? PREPARATION_TICKS : struck ? FLIGHT_TICKS : AIM_TICKS;
        return Math.max(1, ticks / 20);
    }

    public void finishAttempt(boolean scored) {
        if (winner != null)
            throw new IllegalStateException(
                    MessageConfig.codeText("games.SulfurSoccer.shootout.already-finished"));
        if (scored && !struck)
            throw new IllegalStateException(
                    MessageConfig.codeText("games.SulfurSoccer.shootout.shot-required"));
        if (scored) {
            if (shootingSide() == SulfurSoccerSide.RIGHT) rightGoals++;
            else leftGoals++;
        }
        completed++;
        // All eight initial attempts are played. Sudden death is decided only after equal attempts.
        if (completed >= attemptsPerSide * 2 && completed % 2 == 0 && rightGoals != leftGoals)
            winner = rightGoals > leftGoals ? SulfurSoccerSide.RIGHT : SulfurSoccerSide.LEFT;
        elapsed = 0;
        flightTicks = 0;
        struck = false;
    }
}
