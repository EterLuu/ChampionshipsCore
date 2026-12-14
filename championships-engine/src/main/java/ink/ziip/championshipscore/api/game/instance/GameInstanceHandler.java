package ink.ziip.championshipscore.api.game.instance;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.BaseListener;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPickupArrowEvent;

public class GameInstanceHandler extends BaseListener {
    private final BaseGameInstance baseArea;

    public GameInstanceHandler(CorePlugin plugin, BaseGameInstance baseArea) {
        super(plugin);
        this.baseArea = baseArea;
    }

    private boolean isCountdownParticipant(Player player) {
        return baseArea.getGameStageEnum()
                        == ink.ziip.championshipscore.api.game.model.GameStageEnum.COUNTDOWN
                && !baseArea.notAreaPlayer(player);
    }

    private boolean isCountdownMovementFrozen(Player player) {
        if (baseArea.getGameStageEnum()
                != ink.ziip.championshipscore.api.game.model.GameStageEnum.COUNTDOWN) return false;
        return baseArea.countdown()
                .frozen(baseArea.freezeMovementDuringCountdown(), !baseArea.notAreaPlayer(player));
    }

    private boolean isIntroductionParticipant(Player player) {
        return baseArea.isIntroductionPhase() && !baseArea.notAreaPlayer(player);
    }

    private boolean isProtectedParticipant(Player player) {
        return isProtectedParticipant(player, false);
    }

    /** World actions; an interactive introduction may hand them to the game's own handler. */
    private boolean isActionProtectedParticipant(Player player) {
        return isProtectedParticipant(
                player,
                isIntroductionParticipant(player)
                        && baseArea.allowsIntroductionWorldInteraction(player));
    }

    private boolean isProtectedParticipant(Player player, boolean introductionActions) {
        return baseArea.isSpectator(player)
                || (baseArea.isPostGamePending() && !baseArea.notAreaPlayer(player))
                || (isIntroductionParticipant(player) && !introductionActions)
                || isCountdownParticipant(player);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDropItems(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        if (isActionProtectedParticipant(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerPlaceBlock(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (isActionProtectedParticipant(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerBreakBlock(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (isActionProtectedParticipant(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (isActionProtectedParticipant(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (isActionProtectedParticipant(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamageByBlock(EntityDamageByBlockEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (isProtectedParticipant(player)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamageByEntity(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (isProtectedParticipant(player)) {
                event.setCancelled(true);
            }
        }
        if (event.getDamager() instanceof Player player) {
            if (isProtectedParticipant(player)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamaged(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (isProtectedParticipant(player)) {
                event.setCancelled(true);
            }
        }
    }

    @Override
    public void handleRoutedPlayerMoveLow(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (baseArea.isPostGamePending() && !baseArea.notAreaPlayer(player)) {
            if (event.getTo() != null && event.getTo().getY() < player.getWorld().getMinHeight())
                player.teleport(baseArea.getSpectatorSpawnLocation());
            return;
        }
        if (plugin.getGameManager().getSpectatorManager().isGameSpectator(player.getUniqueId())) {
            if (event.getTo() != null && event.getTo().getY() < -64D)
                player.teleport(baseArea.getSpectatorSpawnLocation());
            return;
        }
        if (event.getTo() != null
                && event.getTo().getY() < -50
                && isIntroductionParticipant(player)) {
            org.bukkit.Location safe = baseArea.resolveParticipantIntroductionSpawn(player);
            player.teleport(
                    safe != null
                            ? safe
                            : baseArea.getPreparationTeleportLocation(
                                    baseArea.getSpectatorSpawnLocation()));
            return;
        }
        if (isCountdownMovementFrozen(player)
                && baseArea.getGameTypeEnum()
                        == ink.ziip.championshipscore.api.game.model.GameTypeEnum.Bingo) {
            ink.ziip.championshipscore.platform.bukkit.bingo.BingoCountdownMovement.constrain(
                    event);
            return;
        }
        if (isCountdownMovementFrozen(player)
                && event.getTo() != null
                && (event.getFrom().getX() != event.getTo().getX()
                        || event.getFrom().getY() != event.getTo().getY()
                        || event.getFrom().getZ() != event.getTo().getZ())) {
            event.setCancelled(true);
            return;
        }
        // External spectators may freely explore the world's loaded space. Their game mode and
        // interaction protection are still enforced by this handler.
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerPickupItem(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (isActionProtectedParticipant(player)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerPickupArrow(PlayerPickupArrowEvent event) {
        Player player = event.getPlayer();
        if (isActionProtectedParticipant(player)) {
            event.setCancelled(true);
        }
    }
}
