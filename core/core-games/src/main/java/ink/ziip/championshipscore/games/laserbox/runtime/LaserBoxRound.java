package ink.ziip.championshipscore.games.laserbox.runtime;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.games.laser.mechanics.LaserStance;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponSelection;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponState;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Pure match state. Tick deadlines prevent cooldown/respawn races across disconnects. */
final class LaserBoxRound {
    private static final int RESPAWN_TICKS = 80;

    static final int INITIAL_TRANSFER = 5;
    private final int totalScore;
    private int right;

    LaserBoxRound() {
        this(GamesConfig.defaults().laserBox().rules().initialSideScore());
    }

    private final ServerTickClock respawnClock;

    LaserBoxRound(int initialScore) {
        this(initialScore, null);
    }

    LaserBoxRound(int initialScore, ServerTickClock clock) {
        respawnClock = clock == null ? new ServerTickClock(() -> tick) : clock;
        right = initialScore;
        totalScore = 2 * initialScore;
    }

    private int tick;
    private boolean finished;
    private final LaserWeaponState weapons = new LaserWeaponState();
    private final Map<UUID, LaserWeaponSelection> selections = new HashMap<>();
    private final Map<UUID, Double> health = new HashMap<>();
    private final Map<UUID, Long> respawns = new HashMap<>();
    private final Map<UUID, Integer> shields = new HashMap<>();
    private final Map<UUID, Integer> protection = new HashMap<>();
    private final Map<UUID, Integer> kills = new HashMap<>();

    enum DamageResult {
        IGNORED,
        SHIELD,
        DAMAGED,
        ELIMINATED
    }

    private static final double MAX_HEALTH = 100.0D;

    int right() {
        return right;
    }

    int left() {
        return totalScore - right;
    }

    int tick() {
        return tick;
    }

    void advance() {
        if (!finished) tick++;
    }

    /** Kill transfers increase every 30 seconds in the 90-second round. */
    int transfer() {
        if (tick < 600) return INITIAL_TRANSFER; // 0:00-0:30
        if (tick < 1200) return 7; // 0:30-1:00
        return 10; // 1:00-1:30
    }

    boolean finished() {
        return finished;
    }

    boolean finish() {
        if (finished) return false;
        finished = true;
        weapons.close();
        selections.values().forEach(LaserWeaponSelection::lock);
        selections.clear();
        return true;
    }

    boolean ready(UUID player) {
        return !finished && !respawns.containsKey(player);
    }

    LaserWeaponState.FireResult shoot(UUID player, LaserGun gun) {
        var result = weapons.shoot(player, gun, tick, ready(player));
        if (result == LaserWeaponState.FireResult.FIRED) lockSelection(player);
        return result;
    }

    void beginLife(UUID player) {
        if (ready(player))
            selections.computeIfAbsent(player, ignored -> new LaserWeaponSelection(tick));
    }

    LaserWeaponSelection selection(UUID player) {
        return selections.get(player);
    }

    private void lockSelection(UUID player) {
        LaserWeaponSelection selection = selections.get(player);
        if (selection != null) selection.lock();
    }

    double spreadDegrees(UUID player, LaserGun gun) {
        return gun.spreadDegrees(weapons.burstShot(player));
    }

    LaserStance stance() {
        return weapons.stance();
    }

    int burstShot(UUID player) {
        return weapons.burstShot(player);
    }

    LaserWeaponState.ReloadChange hold(UUID player, LaserGun held) {
        return weapons.hold(player, held, tick, ready(player));
    }

    /** A sword hit commits the player to this life's gun, exactly as a shot does. */
    boolean melee(UUID player) {
        boolean landed = weapons.melee(player, tick, ready(player));
        if (landed) lockSelection(player);
        return landed;
    }

    boolean requestReload(UUID player, LaserGun gun) {
        return weapons.requestReload(player, gun, tick, ready(player));
    }

    boolean reloading(UUID player) {
        return weapons.reloading(player);
    }

    LaserGun reloadGun(UUID player) {
        return weapons.reloadGun(player);
    }

    int reloadRemaining(UUID player) {
        return weapons.reloadRemaining(player, tick);
    }

    int ammo(UUID player, LaserGun gun) {
        return weapons.ammo(player, gun);
    }

    double health(UUID player) {
        return health.getOrDefault(player, MAX_HEALTH);
    }

    /** Applies one weapon hit while preserving the existing shield and score-transfer rules. */
    DamageResult damage(
            UUID victim,
            boolean victimOnRight,
            boolean bypassShield,
            UUID attacker,
            double amount) {
        return damage(victim, victimOnRight, bypassShield, attacker, amount, true);
    }

    DamageResult damage(
            UUID victim,
            boolean victimOnRight,
            boolean bypassShield,
            UUID attacker,
            double amount,
            boolean transferScore) {
        if (!ready(victim) || protectedFromHits(victim)) return DamageResult.IGNORED;
        int shield = shield(victim);
        if (!bypassShield && shield > 0) {
            if (shield == 1) shields.remove(victim);
            else shields.put(victim, shield - 1);
            return DamageResult.SHIELD;
        }
        if (amount > 0) lockSelection(victim);
        double remaining = health(victim) - Math.max(0.0D, amount);
        if (remaining > 0.0D) {
            health.put(victim, remaining);
            return DamageResult.DAMAGED;
        }
        health.remove(victim);
        shields.remove(victim);
        respawns.put(victim, respawnClock.tick() + RESPAWN_TICKS);
        if (transferScore)
            right = Math.clamp(right + (victimOnRight ? -transfer() : transfer()), 0, totalScore);
        if (attacker != null && !attacker.equals(victim)) kills.merge(attacker, 1, Integer::sum);
        return DamageResult.ELIMINATED;
    }

    void shield(UUID player, int hits) {
        if (ready(player)) shields.put(player, hits);
    }

    int shield(UUID player) {
        return shields.getOrDefault(player, 0);
    }

    void protect(UUID player) {
        protection.put(player, tick + 80);
    }

    boolean protectedFromHits(UUID player) {
        return protection.getOrDefault(player, 0) > tick;
    }

    int protectionRemaining(UUID player) {
        return Math.max(0, protection.getOrDefault(player, 0) - tick);
    }

    /**
     * Smoke is cover only. Environmental eliminations can bypass shields, but never spawn
     * protection.
     */
    boolean hit(UUID victim, boolean victimOnRight, boolean bypassShield, UUID attacker) {
        return damage(victim, victimOnRight, bypassShield, attacker, MAX_HEALTH)
                == DamageResult.ELIMINATED;
    }

    int kills(UUID player) {
        return kills.getOrDefault(player, 0);
    }

    void destroyShield(UUID player) {
        shields.remove(player);
    }

    int respawnRemaining(UUID player) {
        Long deadline = respawns.get(player);
        return deadline == null ? 0 : (int) Math.max(0L, deadline - respawnClock.tick());
    }

    boolean respawning(UUID player) {
        return respawns.containsKey(player);
    }

    boolean respawn(UUID player) {
        if (finished || !respawning(player) || respawnRemaining(player) > 0) return false;
        respawns.remove(player);
        selections.put(player, new LaserWeaponSelection(tick));
        weapons.forget(player);
        health.remove(player);
        protect(player);
        return true;
    }

    void disconnect(UUID player) {
        lockSelection(player);
        shields.remove(player);
        weapons.forget(player);
        health.remove(player);
        protection.remove(player);
        respawns.putIfAbsent(player, respawnClock.tick() + RESPAWN_TICKS);
    }

    void forfeit(boolean rightLost) {
        right = rightLost ? 0 : totalScore;
    }

    void practiceGun(UUID player, LaserGun gun) {
        weapons.equip(player, gun);
    }

    /** The gun being tried out in the lesson; picking up another one starts a full magazine. */
    LaserGun practicing(UUID player) {
        return weapons.equipped(player);
    }
}
