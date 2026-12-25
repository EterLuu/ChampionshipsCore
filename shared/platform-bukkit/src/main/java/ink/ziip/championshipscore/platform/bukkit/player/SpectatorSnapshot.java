package ink.ziip.championshipscore.platform.bukkit.player;

import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;

/** Captured on the entity thread before the first application of a temporary spectator mode. */
public record SpectatorSnapshot(
        GameMode mode,
        boolean allowFlight,
        boolean flying,
        boolean invulnerable,
        boolean collidable,
        boolean noPhysics,
        boolean affectsSpawning,
        boolean canPickupItems,
        boolean sleepingIgnored,
        float flySpeed,
        float walkSpeed,
        PlayerEffectSnapshot effects,
        float fallDistance,
        int fireTicks) {
    public static SpectatorSnapshot capture(Player player) {
        return capture(player, ServerTickClock.SERVER);
    }

    public static SpectatorSnapshot capture(Player player, ServerTickClock clock) {
        return new SpectatorSnapshot(
                player.getGameMode(),
                player.getAllowFlight(),
                player.isFlying(),
                // Generic damage immunity also includes the short dimension-transfer
                // grace period. Only the explicit flag may be written back permanently.
                PlayerStateService.markedInvulnerable(player),
                player.isCollidable(),
                player.hasNoPhysics(),
                player.getAffectsSpawning(),
                player.getCanPickupItems(),
                player.isSleepingIgnored(),
                player.getFlySpeed(),
                player.getWalkSpeed(),
                new PlayerEffectSnapshot(player, clock::tick),
                player.getFallDistance(),
                player.getFireTicks());
    }

    public void restoreFlags(Player player) {
        player.setAllowFlight(allowFlight);
        player.setFlying(allowFlight && flying);
        player.setInvulnerable(invulnerable);
        player.setCollidable(collidable);
        player.setNoPhysics(noPhysics);
        player.setAffectsSpawning(affectsSpawning);
        player.setCanPickupItems(canPickupItems);
        player.setSleepingIgnored(sleepingIgnored);
        player.setFlySpeed(flySpeed);
        player.setWalkSpeed(walkSpeed);
        player.setFallDistance(fallDistance);
        player.setFireTicks(fireTicks);
    }
}
