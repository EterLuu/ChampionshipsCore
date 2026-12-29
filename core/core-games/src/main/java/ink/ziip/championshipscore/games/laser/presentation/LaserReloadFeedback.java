package ink.ziip.championshipscore.games.laser.presentation;

import ink.ziip.championshipscore.games.laser.model.LaserGun;

import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Reload overlay and sounds. The client restarts its overlay from full on every cooldown packet, so
 * one is sent only when a reload starts or ends; refreshing it would make the sweep jump back.
 */
public final class LaserReloadFeedback {
    private LaserReloadFeedback() {}

    public static void started(Player player, LaserGun gun, int remainingTicks) {
        player.setCooldown(gun.material(), remainingTicks);
        play(player, Sound.ITEM_CROSSBOW_LOADING_START, 0.85F, 0.9F);
    }

    /** The gun left the main hand; whether progress survives is the weapon state's decision. */
    public static void stopped(Player player, LaserGun gun) {
        player.setCooldown(gun.material(), 0);
    }

    public static void completed(Player player, LaserGun gun) {
        player.setCooldown(gun.material(), 0);
        play(player, Sound.ITEM_CROSSBOW_LOADING_END, 0.28F, 1.05F);
    }

    private static void play(Player player, Sound sound, float volume, float pitch) {
        World world = player.getWorld();
        if (world != null) world.playSound(player.getLocation(), sound, volume, pitch);
    }
}
