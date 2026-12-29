package ink.ziip.championshipscore.games.lasershowdown.runtime;

import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunMenu;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import io.papermc.paper.event.entity.EntityLungeEvent;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;

import org.bukkit.GameMode;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;

/** Event boundary for the laser implementation of Laser Showdown. */
public final class LaserShowdownEvents {
    private final LaserShowdownSession session;

    private boolean participant(org.bukkit.entity.Player player) {
        return session != null && !session.slot().notAreaPlayer(player);
    }

    public void interact(PlayerInteractEvent event) {
        if (!participant(event.getPlayer())) return;
        org.bukkit.entity.Player player = event.getPlayer();
        if (session.stage() == GameStageEnum.PREPARATION
                || session.stage() == GameStageEnum.COUNTDOWN) {
            event.setCancelled(true);
            if (event.getHand() == EquipmentSlot.HAND && session.holdsGunSelector(player))
                session.openGunMenu(player);
            return;
        }
        if (session.stage() != GameStageEnum.PROGRESS) return;
        event.setUseInteractedBlock(Event.Result.DENY);
        if (event.getHand() != EquipmentSlot.HAND) {
            event.setCancelled(true);
            return;
        }
        boolean left =
                event.getAction() == Action.LEFT_CLICK_AIR
                        || event.getAction() == Action.LEFT_CLICK_BLOCK;
        boolean right =
                event.getAction() == Action.RIGHT_CLICK_AIR
                        || event.getAction() == Action.RIGHT_CLICK_BLOCK;
        if (left) {
            event.setUseItemInHand(Event.Result.DENY);
            session.fireFromLeftClick(player);
        } else if (right) {
            if (session.holdsSniper(player)) {
                event.setUseItemInHand(Event.Result.DENY);
                session.beginAiming(player);
            } else if (session.holdsGun(player)) {
                event.setUseItemInHand(
                        session.holdsRightClickAutomaticGun(player)
                                ? Event.Result.ALLOW
                                : Event.Result.DENY);
                session.fireFromRightClick(player);
            } else {
                event.setCancelled(true);
                if (session.holdsGunSelector(player)) session.openGunMenu(player);
            }
        }
    }

    public void animation(PlayerAnimationEvent event) {
        if (participant(event.getPlayer())
                && event.getAnimationType() == PlayerAnimationType.ARM_SWING)
            session.fireFromLeftClick(event.getPlayer());
    }

    public void armSwing(PlayerArmSwingEvent event) {
        if (event.getHand() == EquipmentSlot.HAND && participant(event.getPlayer()))
            session.fireFromLeftClick(event.getPlayer());
    }

    public void lunge(EntityLungeEvent event) {
        if (event.getEntity() instanceof org.bukkit.entity.Player player
                && participant(player)
                && session.holdsRightClickAutomaticGun(player)) event.setCancelled(true);
    }

    public void damage(EntityDamageEvent event) {
        if (event.getEntity() instanceof org.bukkit.entity.Player player && participant(player))
            event.setCancelled(true);
    }

    /** Cancelled before vanilla resolves the swing: no knockback, sweep or attacker slowdown. */
    public void melee(PrePlayerAttackEntityEvent event) {
        if (participant(event.getPlayer()) && session.melee(event.getPlayer(), event.getAttacked()))
            event.setCancelled(true);
    }

    public void attack(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof org.bukkit.entity.Player player && participant(player)) {
            session.fireFromLeftClick(player);
            event.setCancelled(true);
        }
    }

    public void drop(PlayerDropItemEvent event) {
        if (participant(event.getPlayer())) event.setCancelled(true);
    }

    public void swap(PlayerSwapHandItemsEvent event) {
        if (!participant(event.getPlayer())) return;
        event.setCancelled(true);
        session.reloadFromSwap(event.getPlayer());
    }

    public void heldItem(PlayerItemHeldEvent event) {
        if (participant(event.getPlayer()))
            session.heldItemChanged(event.getPlayer(), event.getNewSlot());
    }

    public void click(InventoryClickEvent event) {
        if (LaserGunMenu.handleClick(session, event)) return;
        if (event.getWhoClicked() instanceof org.bukkit.entity.Player player && participant(player))
            event.setCancelled(true);
    }

    public void close(InventoryCloseEvent event) {
        LaserGunMenu.handleClose(session, event);
    }

    public void drag(InventoryDragEvent event) {
        if (LaserGunMenu.handleDrag(session, event)) return;
        if (event.getWhoClicked() instanceof org.bukkit.entity.Player player && participant(player))
            event.setCancelled(true);
    }

    public void hunger(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof org.bukkit.entity.Player player && participant(player))
            event.setCancelled(true);
    }

    public void blockBreak(BlockBreakEvent event) {
        if (participant(event.getPlayer())) event.setCancelled(true);
    }

    public void blockPlace(BlockPlaceEvent event) {
        if (participant(event.getPlayer())) event.setCancelled(true);
    }

    public void interactEntity(PlayerInteractEntityEvent event) {
        if (!participant(event.getPlayer())) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (session.holdsSniper(event.getPlayer())) session.beginAiming(event.getPlayer());
        else if (session.holdsGun(event.getPlayer())) session.fireFromRightClick(event.getPlayer());
    }

    public void respawn(PlayerRespawnEvent event) {
        if (!participant(event.getPlayer()) || session.stage() == GameStageEnum.LOADING) return;
        var target = session.spectatorSpawn();
        if (target != null && target.getWorld() != null) event.setRespawnLocation(target);
    }

    public void handleRoutedPlayerMoveHigh(PlayerMoveEvent event) {
        if (!participant(event.getPlayer()) || session.slot().isIntroductionPhase()) return;
        var player = event.getPlayer();
        if (session.notInPlayerArena(player, event.getTo())) {
            if (session.stage() == GameStageEnum.PREPARATION
                    || session.stage() == GameStageEnum.COUNTDOWN)
                session.teleportPlayerToSpawnLocation(player);
            else if (session.stage() == GameStageEnum.PROGRESS
                    && player.getGameMode() == GameMode.ADVENTURE) session.returnToArena(player);
        }
    }

    LaserShowdownEvents(LaserShowdownSession session) {
        this.session = session;
    }

    void open(EventScope events) {
        events.on(PlayerInteractEvent.class, EventPriority.HIGHEST, false, this::interact);
        events.on(PlayerAnimationEvent.class, EventPriority.HIGHEST, false, this::animation);
        events.on(PlayerArmSwingEvent.class, EventPriority.HIGHEST, false, this::armSwing);
        events.on(EntityLungeEvent.class, EventPriority.HIGHEST, false, this::lunge);
        events.on(EntityDamageEvent.class, EventPriority.HIGHEST, false, this::damage);
        events.on(PrePlayerAttackEntityEvent.class, EventPriority.HIGHEST, false, this::melee);
        events.on(EntityDamageByEntityEvent.class, EventPriority.HIGHEST, false, this::attack);
        events.on(PlayerDropItemEvent.class, EventPriority.NORMAL, false, this::drop);
        events.on(PlayerSwapHandItemsEvent.class, EventPriority.NORMAL, false, this::swap);
        events.on(PlayerItemHeldEvent.class, EventPriority.HIGHEST, false, this::heldItem);
        events.on(InventoryClickEvent.class, EventPriority.NORMAL, false, this::click);
        events.on(InventoryCloseEvent.class, EventPriority.NORMAL, false, this::close);
        events.on(InventoryDragEvent.class, EventPriority.NORMAL, false, this::drag);
        events.on(FoodLevelChangeEvent.class, EventPriority.NORMAL, false, this::hunger);
        events.on(BlockBreakEvent.class, EventPriority.HIGHEST, false, this::blockBreak);
        events.on(BlockPlaceEvent.class, EventPriority.HIGHEST, false, this::blockPlace);
        events.on(
                PlayerInteractEntityEvent.class,
                EventPriority.HIGHEST,
                false,
                this::interactEntity);
        events.on(PlayerRespawnEvent.class, EventPriority.NORMAL, false, this::respawn);
        events.onMove(EventPriority.HIGH, this::handleRoutedPlayerMoveHigh);
    }
}
