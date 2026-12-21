package ink.ziip.championshipscore.core.game.event;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.framework.*;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPickupArrowEvent;

/** Shared passive protections. Interactive lessons may grant world actions but never damage. */
public final class MatchProtectionTrait implements Listener, MechanicTrait<GameStageEnum> {
    private final RuntimePlugin plugin;
    private final ArenaSlot<?> baseArea;
    private final EventScope scope;

    @Override
    public void onAttach(PhaseGraph<GameStageEnum> graph) {
        scope.protect(this);
    }

    public MatchProtectionTrait(RuntimePlugin plugin, ArenaSlot<?> baseArea, EventScope scope) {
        this.plugin = plugin;
        this.baseArea = baseArea;
        this.scope = java.util.Objects.requireNonNull(scope);
    }

    private boolean isCountdownParticipant(Player player) {
        return baseArea.getGameStageEnum() == GameStageEnum.COUNTDOWN
                && !baseArea.notAreaPlayer(player);
    }

    private boolean isCountdownMovementFrozen(Player player) {
        if (baseArea.getGameStageEnum() != GameStageEnum.COUNTDOWN) return false;
        return baseArea.freezeMovementDuringCountdown() && !baseArea.notAreaPlayer(player);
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
                || baseArea.isManagedSpectator(player)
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

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (baseArea.isPostGamePending() && !baseArea.notAreaPlayer(player)) {
            if (event.getTo() != null && event.getTo().getY() < player.getWorld().getMinHeight())
                baseArea.recovery().rescueFromVoid(player);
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
            org.bukkit.Location safe = baseArea.introductionSpawn(player);
            player.teleport(
                    safe != null
                            ? safe
                            : baseArea.getPreparationTeleportLocation(
                                    baseArea.getSpectatorSpawnLocation()));
            return;
        }
        // A frozen countdown must not pin a rescued connection below the build limit.
        if (event.getTo() != null
                && event.getTo().getY() < event.getTo().getWorld().getMinHeight()
                && (isCountdownParticipant(player)
                        || baseArea.getGameStageEnum() == GameStageEnum.PREPARATION
                                && !baseArea.notAreaPlayer(player))) {
            player.setFallDistance(0);
            plugin.getMovementAuthority().setVelocity(player, new org.bukkit.util.Vector(), 5);
            baseArea.handlePlayerJoin(player);
            return;
        }
        if (isCountdownMovementFrozen(player)
                && baseArea.getGameTypeEnum()
                        == ink.ziip.championshipscore.spi.game.GameTypeEnum.Bingo) {
            ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoCountdownMovement.constrain(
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
