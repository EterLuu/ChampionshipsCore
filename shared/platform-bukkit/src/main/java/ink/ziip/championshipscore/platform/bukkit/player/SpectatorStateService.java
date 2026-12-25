package ink.ziip.championshipscore.platform.bukkit.player;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Stateless common flags; each server's spectator manager owns identity and restoration. */
public final class SpectatorStateService {
    // Mode inspection must also work during configuration loading before potion registries exist.
    private static final class Effects {
        private static final PotionEffect NIGHT_VISION =
                new PotionEffect(
                        PotionEffectType.NIGHT_VISION,
                        PotionEffect.INFINITE_DURATION,
                        0,
                        true,
                        false,
                        false);
    }

    private SpectatorStateService() {}

    public static boolean isSpectatorMode(GameMode mode) {
        return mode == GameMode.SPECTATOR;
    }

    public static boolean isSpectatorPacket(
            com.github.retrooper.packetevents.protocol.player.GameMode mode) {
        return mode == com.github.retrooper.packetevents.protocol.player.GameMode.SPECTATOR;
    }

    public static GameMode introductionMode(boolean spectator) {
        return spectator ? GameMode.SPECTATOR : GameMode.ADVENTURE;
    }

    public static void setDisplayVisible(
            org.bukkit.plugin.Plugin plugin,
            Player viewer,
            org.bukkit.entity.Display display,
            boolean visible) {
        if (visible) viewer.showEntity(plugin, display);
        else viewer.hideEntity(plugin, display);
    }

    public static void apply(Player player, boolean nightVision) {
        if (player.getGameMode() != GameMode.SPECTATOR) player.setGameMode(GameMode.SPECTATOR);
        if (player.getGameMode() != GameMode.SPECTATOR) return;
        PlayerStateService.markMatchState(player);
        if (player.isInsideVehicle()) player.leaveVehicle();
        if (player.getSpectatorTarget() != null) player.setSpectatorTarget(null);
        player.setAllowFlight(true);
        player.setFlying(true);
        player.setCollidable(false);
        player.setNoPhysics(true);
        player.setInvulnerable(true);
        player.setAffectsSpawning(false);
        player.setCanPickupItems(false);
        player.setSleepingIgnored(true);
        player.setFallDistance(0F);
        player.setFireTicks(0);
        setNightVision(player, nightVision);
    }

    public static void setNightVision(Player player, boolean enabled) {
        if (enabled) player.addPotionEffect(Effects.NIGHT_VISION);
        else player.removePotionEffect(PotionEffectType.NIGHT_VISION);
    }

    public static void clear(Player player) {
        player.removePotionEffect(PotionEffectType.NIGHT_VISION);
        resetFlags(player);
    }

    static void resetFlags(Player player) {
        player.setFlying(false);
        player.setAllowFlight(false);
        player.setCollidable(true);
        player.setNoPhysics(false);
        player.setInvulnerable(false);
        player.setAffectsSpawning(true);
        player.setCanPickupItems(true);
        player.setSleepingIgnored(false);
        player.setFallDistance(0F);
        player.setFireTicks(0);
    }
}
