package ink.ziip.championshipscore.games.laser.runtime;

import ink.ziip.championshipscore.games.laser.mechanics.LaserGunMechanics;
import ink.ziip.championshipscore.games.laser.mechanics.LaserStance;
import ink.ziip.championshipscore.games.laser.model.LaserGun;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * One match's weapon state, keyed by player identity. The game owns the clock, eligibility and
 * respawn rules; this component owns magazines, fire deadlines, bursts, reloads and sword cadence.
 * Callers must still use their existing entity-thread and current-session guards for Bukkit IO.
 */
public final class LaserWeaponState implements AutoCloseable {
    /** Three sword hits eliminate a full-health player. */
    public static final double MELEE_DAMAGE = 34.0D;

    /** One hit per native diamond sword recharge, however fast the player clicks. */
    public static final int MELEE_INTERVAL_TICKS = 12;

    public enum FireResult {
        FIRED,
        COOLDOWN,
        RELOADING,
        NOT_READY
    }

    /** What the latest look at the main hand did to the reload. */
    public enum ReloadChange {
        NONE,
        STARTED,
        STOPPED,
        COMPLETED
    }

    private static final class State {
        Double nextShot;
        Integer lastShot;
        int burst;
        Integer ammo;
        LaserGun equipped;
        LaserGun reloadGun;
        int reloadDeadline;

        /** Ticks an empty magazine still needs after its reload was interrupted; zero is none. */
        int reloadOwed;

        int nextMelee;
    }

    private final Map<UUID, State> players = new HashMap<>();
    private final LaserStance stance = new LaserStance();
    private boolean closed;

    /** Shares this match's lifetime: a new life starts steady and a closed match keeps nothing. */
    public LaserStance stance() {
        return stance;
    }

    public synchronized FireResult shoot(UUID player, LaserGun gun, int tick, boolean eligible) {
        if (closed || !eligible || gun == null) return FireResult.NOT_READY;
        completeReload(player, gun, tick);
        State state = players.computeIfAbsent(player, ignored -> new State());
        if (state.reloadGun != null) return FireResult.RELOADING;
        int now = tick * 4;
        if (state.nextShot != null && state.nextShot - tick > 1.0E-9D) return FireResult.COOLDOWN;
        int ammo = state.ammo == null ? gun.magazine() : state.ammo;
        if (ammo <= 0) {
            requestReload(player, gun, tick, eligible);
            return FireResult.RELOADING;
        }
        state.nextShot = LaserGunMechanics.nextShot(tick, state.nextShot, gun);
        state.burst = LaserGunMechanics.burstShot(now, state.lastShot, state.burst);
        state.lastShot = now;
        state.ammo = ammo - 1;
        if (ammo == 1) requestReload(player, gun, tick, eligible);
        return FireResult.FIRED;
    }

    public synchronized boolean requestReload(
            UUID player, LaserGun gun, int tick, boolean eligible) {
        if (closed
                || !eligible
                || gun == null
                || reloading(player)
                || ammo(player, gun) >= gun.magazine()) return false;
        State state = players.computeIfAbsent(player, ignored -> new State());
        state.reloadGun = gun;
        state.reloadDeadline = tick + (state.reloadOwed > 0 ? state.reloadOwed : gun.reloadTicks());
        return true;
    }

    /**
     * Follows the main hand; call it every tick and before anything that depends on the reload.
     * Leaving the gun abandons a reload that still has rounds to fall back on, so a quick swap
     * makes it fire again. An empty magazine has nothing to fall back on: it keeps its progress and
     * reloads by itself whenever the gun is in hand.
     */
    public synchronized ReloadChange hold(UUID player, LaserGun held, int tick, boolean eligible) {
        State state = players.get(player);
        if (closed || state == null) return ReloadChange.NONE;
        if (state.reloadGun != null && state.reloadGun != held) {
            boolean empty = ammo(player, state.reloadGun) <= 0;
            int remaining = Math.max(1, state.reloadDeadline - tick);
            cancelReload(player);
            if (empty) state.reloadOwed = remaining;
            return ReloadChange.STOPPED;
        }
        if (!eligible || held == null) return ReloadChange.NONE;
        if (completeReload(player, held, tick)) return ReloadChange.COMPLETED;
        return ammo(player, held) <= 0 && requestReload(player, held, tick, true)
                ? ReloadChange.STARTED
                : ReloadChange.NONE;
    }

    /** Claims one sword hit; clicks faster than the cadence land nothing. */
    public synchronized boolean melee(UUID player, int tick, boolean eligible) {
        if (closed || !eligible) return false;
        State state = players.computeIfAbsent(player, ignored -> new State());
        if (state.nextMelee > tick) return false;
        state.nextMelee = tick + MELEE_INTERVAL_TICKS;
        return true;
    }

    public synchronized boolean completeReload(UUID player, LaserGun heldGun, int tick) {
        State state = players.get(player);
        if (closed
                || heldGun == null
                || state == null
                || state.reloadGun != heldGun
                || state.reloadDeadline > tick) return false;
        state.reloadGun = null;
        state.reloadOwed = 0;
        state.ammo = heldGun.magazine();
        return true;
    }

    public synchronized boolean reloading(UUID player) {
        return reloadGun(player) != null;
    }

    public synchronized LaserGun reloadGun(UUID player) {
        State state = players.get(player);
        return state == null ? null : state.reloadGun;
    }

    /** Drops the reload together with any progress kept for an empty magazine. */
    public synchronized LaserGun cancelReload(UUID player) {
        State state = players.get(player);
        if (state == null) return null;
        LaserGun gun = state.reloadGun;
        state.reloadGun = null;
        state.reloadOwed = 0;
        return gun;
    }

    public synchronized int reloadRemaining(UUID player, int tick) {
        State state = players.get(player);
        return state == null || state.reloadGun == null
                ? 0
                : Math.max(0, state.reloadDeadline - tick);
    }

    public synchronized int ammo(UUID player, LaserGun gun) {
        State state = players.get(player);
        return state == null || state.ammo == null ? gun.magazine() : state.ammo;
    }

    public synchronized int burstShot(UUID player) {
        State state = players.get(player);
        return state == null ? 0 : state.burst;
    }

    /** Equipping changes the magazine while retaining that life's existing shot deadline. */
    public synchronized void equip(UUID player, LaserGun gun) {
        if (closed) return;
        setAmmo(player, gun.magazine());
        cancelReload(player);
        players.get(player).equipped = gun;
    }

    /** The gun last loaded by {@link #equip}, or null when this life has not equipped one. */
    public synchronized LaserGun equipped(UUID player) {
        State state = players.get(player);
        return state == null ? null : state.equipped;
    }

    /** Restores a preserved magazine when reconnecting within the same life. */
    public synchronized void setAmmo(UUID player, int ammo) {
        if (!closed)
            players.computeIfAbsent(player, ignored -> new State()).ammo = Math.max(0, ammo);
    }

    /** A new life or departed player must not retain a reload, burst or shot deadline. */
    public synchronized void forget(UUID player) {
        players.remove(player);
        stance.forget(player);
    }

    /** Terminal for this match; late calls cannot recreate weapon state. */
    @Override
    public synchronized void close() {
        closed = true;
        players.clear();
        stance.close();
    }
}
