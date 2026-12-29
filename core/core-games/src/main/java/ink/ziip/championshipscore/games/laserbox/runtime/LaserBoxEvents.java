package ink.ziip.championshipscore.games.laserbox.runtime;

import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunMenu;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import io.papermc.paper.event.entity.EntityLungeEvent;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;

record LaserBoxEvents(LaserBoxSession session) {
    void open(EventScope events) {
        events.on(PlayerInteractEvent.class, EventPriority.HIGHEST, false, this::interact);
        events.on(EntityDamageEvent.class, EventPriority.HIGHEST, false, this::damage);
        events.on(PrePlayerAttackEntityEvent.class, EventPriority.HIGHEST, false, this::melee);
        events.on(EntityDamageByEntityEvent.class, EventPriority.HIGHEST, false, this::attack);
        events.on(EntityPickupItemEvent.class, EventPriority.HIGHEST, false, this::pickup);
        events.on(PlayerDropItemEvent.class, EventPriority.NORMAL, false, this::drop);
        events.on(PlayerSwapHandItemsEvent.class, EventPriority.NORMAL, false, this::swap);
        events.on(PlayerItemHeldEvent.class, EventPriority.HIGHEST, false, this::heldItem);
        events.on(InventoryClickEvent.class, EventPriority.NORMAL, false, this::click);
        events.on(InventoryCloseEvent.class, EventPriority.NORMAL, false, this::close);
        events.on(InventoryDragEvent.class, EventPriority.NORMAL, false, this::drag);
        events.on(FoodLevelChangeEvent.class, EventPriority.NORMAL, false, this::hunger);
        events.on(BlockBreakEvent.class, EventPriority.NORMAL, false, this::breakBlock);
        events.on(BlockPlaceEvent.class, EventPriority.NORMAL, false, this::placeBlock);
        events.on(
                PlayerInteractEntityEvent.class,
                EventPriority.HIGHEST,
                false,
                this::interactEntity);
        events.on(PlayerRespawnEvent.class, EventPriority.NORMAL, false, this::respawn);
        events.onMove(EventPriority.HIGHEST, this::move);
    }

    void progress(EventScope events) {
        events.on(ItemMergeEvent.class, EventPriority.NORMAL, false, this::merge);
        events.on(ProjectileHitEvent.class, EventPriority.HIGHEST, false, this::projectile);
        combat(events);
    }

    void combat(EventScope events) {
        events.on(PlayerAnimationEvent.class, EventPriority.HIGHEST, false, this::animation);
        events.on(PlayerArmSwingEvent.class, EventPriority.HIGHEST, false, this::armSwing);
        events.on(EntityLungeEvent.class, EventPriority.HIGHEST, false, this::lunge);
    }

    private boolean participant(Player p) {
        return session.current() && session.contains(p.getUniqueId());
    }

    private void interact(PlayerInteractEvent event) {
        if (!participant(event.getPlayer())) return;
        if (session.isIntroductionCombat()) {
            if (event.getHand() != EquipmentSlot.HAND) {
                event.setCancelled(true);
                return;
            }
            event.setCancelled(false);
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(
                    session.holdsRightClickAutomaticGun(event.getPlayer())
                            ? Event.Result.ALLOW
                            : Event.Result.DENY);
            if (event.getAction() == Action.LEFT_CLICK_AIR
                    || event.getAction() == Action.LEFT_CLICK_BLOCK) {
                session.fireFromLeftClick(event.getPlayer());
            } else if (event.getAction() == Action.RIGHT_CLICK_AIR
                    || event.getAction() == Action.RIGHT_CLICK_BLOCK) {
                if (session.loadout().holdsSniper(event.getPlayer()))
                    session.loadout().beginAiming(event.getPlayer());
                else session.fireFromRightClick(event.getPlayer());
            }
            return;
        }
        if (session.slot().isIntroductionPhase()) return;
        if (session.isGunSelectionStage()) {
            event.setCancelled(true);
            // The selector explicitly reopens the menu; clicking a weapon does not.
            if (event.getHand() == EquipmentSlot.HAND
                    && session.loadout().holdsGunSelector(event.getPlayer()))
                session.loadout().openGunMenu(event.getPlayer());
            return;
        }
        Action action = event.getAction();
        boolean rightClick = action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK;
        boolean leftClick = action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK;
        if (leftClick) {
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(Event.Result.DENY);
            if (event.getHand() == EquipmentSlot.HAND) session.fireFromLeftClick(event.getPlayer());
            return;
        }
        if (!rightClick) return;
        if (session.loadout().holdsSniper(event.getPlayer())) {
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(Event.Result.DENY);
            if (event.getHand() == EquipmentSlot.HAND)
                session.loadout().beginAiming(event.getPlayer());
            return;
        }
        if (event.getHand() != EquipmentSlot.HAND) {
            event.setCancelled(true);
            return;
        }
        if (session.loadout().holdsGun(event.getPlayer())) {
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(
                    session.holdsRightClickAutomaticGun(event.getPlayer())
                            ? Event.Result.ALLOW
                            : Event.Result.DENY);
            session.fireFromRightClick(event.getPlayer());
            return;
        }
        event.setCancelled(true);
        session.use(event.getPlayer());
    }

    private void animation(PlayerAnimationEvent event) {
        if (!participant(event.getPlayer())
                || event.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        // Only the sniper uses the left-click path. Other weapons are intentionally right-click
        // weapons, so their native arm swing is ignored and canceled damage remains harmless.
        session.fireFromLeftClick(event.getPlayer());
    }

    /** Handles a main-hand sniper swing; the off hand never fires a gun. */
    private void armSwing(PlayerArmSwingEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !participant(event.getPlayer())) return;
        session.fireFromLeftClick(event.getPlayer());
    }

    private void lunge(EntityLungeEvent event) {
        if (!(event.getEntity() instanceof Player player) || !participant(player)) return;
        if (session.holdsRightClickAutomaticGun(player)) event.setCancelled(true);
    }

    private void damage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player p && participant(p)
                || session.owns(event.getEntity())) event.setCancelled(true);
    }

    /** Cancelled before vanilla resolves the swing: no knockback, sweep or attacker slowdown. */
    private void melee(PrePlayerAttackEntityEvent event) {
        if (participant(event.getPlayer()) && session.melee(event.getPlayer(), event.getAttacked()))
            event.setCancelled(true);
    }

    private void attack(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player p && participant(p)) {
            // Native melee damage is never part of LaserBox. The sniper's left-click path is
            // replayed here when its gold shovel produces an attack packet on a nearby target.
            session.fireFromLeftClick(p);
            event.setCancelled(true);
        } else if (session.owns(event.getDamager())) event.setCancelled(true);
    }

    private void pickup(EntityPickupItemEvent event) {
        if (session.owns(event.getItem())) {
            event.setCancelled(true);
            if (event.getEntity() instanceof Player p && participant(p))
                session.pickup(p, event.getItem(), event.getRemaining());
        } else if (event.getEntity() instanceof Player p && participant(p))
            event.setCancelled(true);
    }

    private void merge(ItemMergeEvent event) {
        if (session.owns(event.getEntity()) || session.owns(event.getTarget()))
            event.setCancelled(true);
    }

    private void projectile(ProjectileHitEvent event) {
        if (!session.owns(event.getEntity())) return;
        event.setCancelled(true);
        session.landed(event.getEntity());
    }

    private void drop(PlayerDropItemEvent event) {
        if (participant(event.getPlayer())) event.setCancelled(true);
    }

    private void swap(PlayerSwapHandItemsEvent event) {
        if (!participant(event.getPlayer())) return;
        event.setCancelled(true);
        session.reloadFromSwap(event.getPlayer());
    }

    private void heldItem(PlayerItemHeldEvent event) {
        if (participant(event.getPlayer()))
            session.heldItemChanged(event.getPlayer(), event.getNewSlot());
    }

    private void click(InventoryClickEvent event) {
        if (LaserGunMenu.handleClick(session, event)) return;
        if (event.getWhoClicked() instanceof Player player && participant(player))
            event.setCancelled(true);
    }

    private void close(InventoryCloseEvent event) {
        LaserGunMenu.handleClose(session, event);
    }

    private void drag(InventoryDragEvent event) {
        if (LaserGunMenu.handleDrag(session, event)) return;
        if (event.getWhoClicked() instanceof Player player && participant(player))
            event.setCancelled(true);
    }

    private void hunger(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player p && participant(p)) event.setCancelled(true);
    }

    private void breakBlock(BlockBreakEvent event) {
        if (participant(event.getPlayer())) event.setCancelled(true);
    }

    private void placeBlock(BlockPlaceEvent event) {
        if (participant(event.getPlayer())) event.setCancelled(true);
    }

    private void interactEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!participant(player)) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (session.loadout().holdsSniper(player)) session.loadout().beginAiming(player);
        else if (session.loadout().holdsGun(player)) session.fireFromRightClick(player);
        else session.use(player);
    }

    private void respawn(PlayerRespawnEvent event) {
        if (!participant(event.getPlayer()) || session.stage() == GameStageEnum.LOADING) return;
        var target =
                session.isIntroductionCombat()
                        ? session.introductionRespawn(event.getPlayer())
                        : session.spectatorSpawn();
        if (target != null && target.getWorld() != null) event.setRespawnLocation(target);
    }

    private void move(PlayerMoveEvent event) {
        if (participant(event.getPlayer())) session.boundary(event.getPlayer());
    }
}
