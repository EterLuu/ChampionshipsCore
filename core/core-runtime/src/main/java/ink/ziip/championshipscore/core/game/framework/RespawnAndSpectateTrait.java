package ink.ziip.championshipscore.core.game.framework;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.function.BooleanSupplier;

/**
 * Delegates connection lifetimes to participant recovery and all role changes to SpectatorManager.
 */
public final class RespawnAndSpectateTrait implements MechanicTrait<GameStageEnum> {
    private final ArenaSlot<?> area;
    private final RuntimePlugin plugin;

    public RespawnAndSpectateTrait(ArenaSlot<?> area, RuntimePlugin plugin) {
        this.area = area;
        this.plugin = plugin;
    }

    public BukkitTask respawn(Player player, long delay, Runnable after) {
        long generation = area.captureGameGeneration();
        return area.scheduleParticipantRecovery(
                player,
                () -> {
                    player.spigot().respawn();
                    if (area.isCurrentParticipantConnection(generation, player)) after.run();
                },
                delay);
    }

    public void restore(Player player, BooleanSupplier move, GameMode mode, Runnable equip) {
        plugin.getGameManager()
                .getSpectatorManager()
                .respawnParticipant(player, area, area.captureGameGeneration(), move, mode, equip);
    }

    public void eliminate(Player player, Location destination) {
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(player, area, destination);
    }

    public void deferElimination(Player player, Location destination, boolean respawn) {
        plugin.getGameManager()
                .getSpectatorManager()
                .scheduleParticipantSpectator(player, area, destination, respawn);
    }

    public boolean teleport(Player player, Location destination) {
        if (destination == null || !area.isGameplayParticipant(player)) return false;
        plugin.getMovementAuthority().notifyServerTeleport(player, 10);
        return player.teleport(destination);
    }
}
