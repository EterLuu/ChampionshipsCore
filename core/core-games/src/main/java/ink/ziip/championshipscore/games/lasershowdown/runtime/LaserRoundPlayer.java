package ink.ziip.championshipscore.games.lasershowdown.runtime;

import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponSelection;

import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Mutable, main-thread state for a single seat. A reconnect retains this object until the player
 * leaves the round.
 */
final class LaserRoundPlayer {
    private static final int PROTECTION_TICKS = 80;
    private static final int RESPAWN_TICKS = 80;
    private LaserWeaponSelection life;
    private double health = 100;
    private int protectionUntil;
    private Integer respawnAt;
    private int slowedUntil;
    private int aimingUntil;
    private boolean speed;
    private boolean slowness;

    void beginLife(int tick) {
        life = new LaserWeaponSelection(tick);
        health = 100;
        protectionUntil = tick + PROTECTION_TICKS;
        respawnAt = null;
        slowedUntil = 0;
        aimingUntil = 0;
    }

    LaserWeaponSelection life() {
        return life;
    }

    double health() {
        return health;
    }

    int protection(int tick) {
        return Math.max(0, protectionUntil - tick);
    }

    void die(int tick) {
        if (respawnAt == null) respawnAt = tick + RESPAWN_TICKS;
    }

    Integer respawnAt() {
        return respawnAt;
    }

    boolean alive() {
        return life != null && respawnAt == null;
    }

    /** A laser hit also slows its target for a second; the sword only deals damage. */
    double takeHit(int tick, double amount) {
        slowedUntil = tick + 20;
        return takeDamage(amount);
    }

    double takeDamage(double amount) {
        health = Math.max(0, health - amount);
        return health;
    }

    boolean slowed(int tick) {
        return slowedUntil > tick;
    }

    void aimUntil(int tick) {
        aimingUntil = tick;
    }

    boolean aiming(int tick) {
        return aimingUntil > tick;
    }

    boolean stopAiming() {
        boolean active = aimingUntil != 0;
        aimingUntil = 0;
        return active;
    }

    void clearMovement(Player player) {
        if (speed) player.removePotionEffect(PotionEffectType.SPEED);
        if (slowness) player.removePotionEffect(PotionEffectType.SLOWNESS);
        speed = false;
        slowness = false;
        slowedUntil = 0;
    }

    void updateMovement(Player player, int speedLevel, int slowLevel) {
        speed = apply(player, PotionEffectType.SPEED, speedLevel, speed);
        slowness = apply(player, PotionEffectType.SLOWNESS, slowLevel, slowness);
    }

    private static boolean apply(Player player, PotionEffectType type, int level, boolean applied) {
        if (level < 0) {
            if (applied) player.removePotionEffect(type);
            return false;
        }
        var current = player.getPotionEffect(type);
        if (current != null && current.getAmplifier() == level && current.getDuration() >= 20)
            return applied;
        if (current != null && current.getAmplifier() != level) player.removePotionEffect(type);
        return player.addPotionEffect(new PotionEffect(type, 40, level, true, false, false))
                || applied;
    }
}
