package ink.ziip.championshipscore.games.dodgebolt.runtime;

import ink.ziip.championshipscore.core.config.message.DodgeboltMessages;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;

public final class DodgeboltEvents {
    private final DodgeboltSession session;

    public DodgeboltEvents(DodgeboltSession session) {
        this.session = session;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onFoodLevelChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player
                && !session.slot().notAreaPlayer(player)
                && event.getFoodLevel() < player.getFoodLevel()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player) || session.slot().notAreaPlayer(player))
            return;
        if (!session.canShoot(player, event.getConsumable())) {
            event.setCancelled(true);
            CoreMessages.sendActionBar(player, session.cantShootReason(player));
            return;
        }
        session.registerShot(player, event.getProjectile());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBowDraw(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)
                || event.getHand() != EquipmentSlot.HAND
                || event.getItem() == null
                || event.getItem().getType() != Material.BOW
                || (event.getAction() != Action.RIGHT_CLICK_AIR
                        && event.getAction() != Action.RIGHT_CLICK_BLOCK)) return;
        if (!session.canShoot(player)) {
            event.setCancelled(true);
            CoreMessages.sendActionBar(player, session.cantShootReason(player));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onProjectileHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Arrow arrow) || !session.isTrackedProjectile(arrow))
            return;
        Player hit = event.getHitEntity() instanceof Player player ? player : null;
        session.resolveProjectile(arrow, hit);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onArrowDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Arrow arrow) || !session.isTrackedProjectile(arrow))
            return;
        event.setCancelled(true);
        Player hit = event.getEntity() instanceof Player player ? player : null;
        session.resolveProjectile(arrow, hit);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && !session.slot().notAreaPlayer(player)) {
            event.setCancelled(true);
            if (session.stage() == GameStageEnum.PROGRESS
                    && session.isAlive(player)
                    && !session.isPaused()
                    && (event.getCause() == EntityDamageEvent.DamageCause.VOID
                            || event.getCause() == EntityDamageEvent.DamageCause.LAVA)) {
                session.eliminate(player, false);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        var side = session.droppedTokenSide(event.getItem());
        if (side == null) return;
        if (!(event.getEntity() instanceof Player player) || !session.canPickUpToken(player, side))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickupComplete(EntityPickupItemEvent event) {
        if (!event.isCancelled()
                && event.getRemaining() == 0
                && event.getEntity() instanceof Player player)
            session.tokenPickedUp(player, event.getItem());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrop(PlayerDropItemEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())) event.setCancelled(true);
    }

    public void handleRoutedPlayerMoveHigh(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (event.getTo() == null || session.slot().isIntroductionPhase()) return;
        if (session.slot().isManagedSpectator(player)) {
            if (!session.allowsSpectator(event.getTo()) && player.getSpectatorTarget() == null)
                event.setTo(session.spectatorSpawn());
            return;
        }
        if (session.slot().notAreaPlayer(player)) return;
        if (session.isEliminatedPlayer(player)) {
            if (!session.allowsSpectator(event.getTo())) session.teleportToSpectatorArea(player);
            return;
        }

        if (session.isPaused() && session.stage() == GameStageEnum.PROGRESS) {
            if (changedBlock(event.getFrom(), event.getTo())) event.setCancelled(true);
            return;
        }
        if (session.stage() == GameStageEnum.PREPARATION
                && session.slot().notInArea(event.getTo())) {
            session.teleportParticipant(player);
            return;
        }
        if (session.stage() != GameStageEnum.PROGRESS || !session.isAlive(player)) return;
        if (session.slot().notInArea(event.getTo())) {
            session.eliminate(player, false);
            return;
        }
        if (!session.inOwnArea(player, event.getTo())
                && changedBlock(event.getFrom(), event.getTo())) {
            event.setCancelled(true);
            CoreMessages.sendActionBar(player, DodgeboltMessages.DODGEBOLT_CANT_CROSS);
            return;
        }
        session.updateArrowAccess(player, event.getTo());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEliminatedInteract(PlayerInteractEvent event) {
        if (session.isEliminatedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEliminatedInteractEntity(PlayerInteractEntityEvent event) {
        if (session.isEliminatedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEliminatedPlace(BlockPlaceEvent event) {
        if (session.isEliminatedPlayer(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerBreak(BlockBreakEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())) event.setCancelled(true);
    }

    private static boolean changedBlock(Location from, Location to) {
        return from.getBlockX() != to.getBlockX()
                || from.getBlockY() != to.getBlockY()
                || from.getBlockZ() != to.getBlockZ();
    }
}
