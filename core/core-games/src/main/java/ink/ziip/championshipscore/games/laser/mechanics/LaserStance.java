package ink.ziip.championshipscore.games.laser.mechanics;

import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * How steady each shooter is, measured from sampled positions. The server does not simulate its own
 * players, so {@link Player#getVelocity()} stays at zero while they walk and keeps a stale sprint
 * impulse for seconds after a jump; it cannot be used to judge movement.
 */
public final class LaserStance implements AutoCloseable {
    /**
     * @param airborne 1 while jumping or falling, easing to 0 over the landing recovery
     */
    public record Reading(boolean moving, double airborne) {
        public static final Reading STEADY = new Reading(false, 0.0D);
    }

    static final int LANDING_RECOVERY_TICKS = 6;

    /** Averaging three ticks absorbs packets that arrive late and are applied together. */
    private static final int WINDOW = 3;

    private static final double MOVING_BLOCKS_PER_TICK = 0.05D;

    /** Any real jump clears this in its first tick; walking down a stair never rises. */
    private static final double JUMP_RISE = 0.1D;

    /** Leaving the ground by up to one step is still walking. */
    private static final double STEP_DROP = 0.6D;

    private static final double TELEPORT_DISTANCE = 4.0D;

    private static final class State {
        final double[] steps = new double[WINDOW];
        int tick;
        double x;
        double z;
        double groundY;
        boolean airborne;
        int lastAirborne;

        State(int tick, double x, double y, double z) {
            reset(tick, x, y, z);
        }

        void reset(int now, double nextX, double y, double nextZ) {
            Arrays.fill(steps, 0.0D);
            tick = now;
            x = nextX;
            z = nextZ;
            groundY = y;
            airborne = false;
            lastAirborne = now - LANDING_RECOVERY_TICKS;
        }

        void vertical(int now, double y, boolean grounded) {
            if (grounded) {
                groundY = y;
                airborne = false;
            } else if (y - groundY > JUMP_RISE || groundY - y > STEP_DROP) airborne = true;
            if (airborne) lastAirborne = now;
        }
    }

    private final Map<UUID, State> players = new HashMap<>();
    private boolean closed;

    /** Called once per match tick for every player who can currently fight. */
    public void sample(Player player, int tick) {
        Location at = player.getLocation();
        sample(player.getUniqueId(), tick, at.getX(), at.getY(), at.getZ(), player.isOnGround());
    }

    synchronized void sample(UUID player, int tick, double x, double y, double z, boolean ground) {
        if (closed) return;
        State state = players.computeIfAbsent(player, ignored -> new State(tick, x, y, z));
        double moved = Math.hypot(x - state.x, z - state.z);
        if (moved > TELEPORT_DISTANCE) state.reset(tick, x, y, z);
        else if (tick != state.tick) {
            state.steps[Math.floorMod(tick, WINDOW)] = moved;
            state.tick = tick;
            state.x = x;
            state.z = z;
        }
        state.vertical(tick, y, ground);
    }

    /** Reads the live ground state, so a shot in the first airborne tick is already unsteady. */
    public Reading read(Player player, int tick) {
        return read(player.getUniqueId(), tick, player.getLocation().getY(), player.isOnGround());
    }

    synchronized Reading read(UUID player, int tick, double y, boolean grounded) {
        State state = players.get(player);
        if (state == null) return new Reading(false, grounded ? 0.0D : 1.0D);
        state.vertical(tick, y, grounded);
        double recovery = (tick - state.lastAirborne) / (double) LANDING_RECOVERY_TICKS;
        return new Reading(
                Arrays.stream(state.steps).sum() / WINDOW > MOVING_BLOCKS_PER_TICK,
                Math.clamp(1.0D - recovery, 0.0D, 1.0D));
    }

    public synchronized void forget(UUID player) {
        players.remove(player);
    }

    @Override
    public synchronized void close() {
        closed = true;
        players.clear();
    }
}
