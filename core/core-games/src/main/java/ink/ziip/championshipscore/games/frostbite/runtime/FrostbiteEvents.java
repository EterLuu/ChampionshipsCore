package ink.ziip.championshipscore.games.frostbite.runtime;

import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.games.frostbite.model.FrostbiteItem;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;

public final class FrostbiteEvents {
    private final FrostbiteSession session;

    public void handleRoutedPlayerMoveLow(PlayerMoveEvent e) {
        session.move(e);
    }

    public void damage(EntityDamageEvent e) {
        if (e instanceof EntityDamageByEntityEvent by
                && by.getDamager() instanceof Player attacker) {
            if (e.getEntity() instanceof Player victim
                    && (session.participant(victim) || session.participant(attacker))) {
                if (!e.isCancelled()) session.melee(attacker, victim);
                e.setCancelled(true);
                return;
            }
            if (session.prop(e.getEntity())) {
                session.strikeProp(attacker, e.getEntity());
                e.setCancelled(true);
                return;
            }
            if (session.participant(attacker)) {
                e.setCancelled(true);
                return;
            }
        }
        if (e.getEntity() instanceof Player p && session.participant(p)
                || session.prop(e.getEntity())) e.setCancelled(true);
        if (e instanceof EntityDamageByEntityEvent by && session.ownedProjectile(by.getDamager()))
            e.setCancelled(true);
    }

    public void interact(PlayerInteractEvent e) {
        if (!session.participant(e.getPlayer())) return;
        boolean bow =
                session.item(e.getItem()) == FrostbiteItem.BOW && session.playing(e.getPlayer());
        e.setUseInteractedBlock(Event.Result.DENY);
        if (!bow) e.setUseItemInHand(Event.Result.DENY);
        if (e.getHand() == EquipmentSlot.HAND && e.getAction().isRightClick())
            session.use(e.getPlayer());
    }

    public void interactEntity(PlayerInteractEntityEvent e) {
        if (session.participant(e.getPlayer()) || session.prop(e.getRightClicked()))
            e.setCancelled(true);
    }

    public void manipulate(PlayerArmorStandManipulateEvent e) {
        if (session.participant(e.getPlayer()) || session.prop(e.getRightClicked()))
            e.setCancelled(true);
    }

    public void hit(ProjectileHitEvent e) {
        session.hit(e);
    }

    public void areaEffectCloud(AreaEffectCloudApplyEvent e) {
        session.areaEffectCloud(e);
    }

    public void shoot(EntityShootBowEvent e) {
        session.shoot(e);
    }

    public void teleport(PlayerTeleportEvent e) {
        session.teleportEvent(e);
    }

    public void respawn(PlayerRespawnEvent e) {
        session.respawnEvent(e);
    }

    public void swap(PlayerSwapHandItemsEvent e) {
        if (session.participant(e.getPlayer())) e.setCancelled(true);
    }

    public void drop(PlayerDropItemEvent e) {
        if (session.participant(e.getPlayer())) e.setCancelled(true);
    }

    public void pickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && session.participant(p)) e.setCancelled(true);
    }

    public void arrow(PlayerPickupArrowEvent e) {
        if (session.participant(e.getPlayer())) e.setCancelled(true);
    }

    public void food(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && session.participant(p)) e.setCancelled(true);
    }

    public void inventory(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && session.participant(p)) e.setCancelled(true);
    }

    public void drag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && session.participant(p)) e.setCancelled(true);
    }

    public void place(BlockPlaceEvent e) {
        if (session.participant(e.getPlayer())) e.setCancelled(true);
    }

    public void blockBreak(BlockBreakEvent e) {
        if (session.participant(e.getPlayer())) e.setCancelled(true);
    }

    public void bucket(PlayerBucketEmptyEvent e) {
        if (session.participant(e.getPlayer())) e.setCancelled(true);
    }

    public void bucketFill(PlayerBucketFillEvent e) {
        if (session.participant(e.getPlayer())) e.setCancelled(true);
    }

    // World rules also apply while waiting and during map editing.
    public void iceForm(BlockFormEvent e) {
        if (!e.getBlock().getWorld().getName().equals(session.slot().getWorldName())) return;
        if (e.getBlock().getType() == Material.WATER && e.getNewState().getType() == Material.ICE)
            e.setCancelled(true);
    }

    public void iceFade(BlockFadeEvent e) {
        if (!e.getBlock().getWorld().getName().equals(session.slot().getWorldName())) return;
        Material material = e.getBlock().getType();
        if (material == Material.ICE || material == Material.FROSTED_ICE) e.setCancelled(true);
    }

    FrostbiteEvents(FrostbiteSession session) {
        this.session = session;
    }

    void open(EventScope events) {
        events.on(EntityDamageEvent.class, EventPriority.HIGH, false, this::damage);
        events.on(PlayerInteractEvent.class, EventPriority.NORMAL, false, this::interact);
        events.on(
                PlayerInteractEntityEvent.class, EventPriority.NORMAL, false, this::interactEntity);
        events.on(
                PlayerArmorStandManipulateEvent.class,
                EventPriority.NORMAL,
                false,
                this::manipulate);
        events.on(ProjectileHitEvent.class, EventPriority.NORMAL, false, this::hit);
        events.on(
                AreaEffectCloudApplyEvent.class,
                EventPriority.NORMAL,
                false,
                this::areaEffectCloud);
        events.on(EntityShootBowEvent.class, EventPriority.NORMAL, true, this::shoot);
        events.on(PlayerTeleportEvent.class, EventPriority.NORMAL, false, this::teleport);
        events.on(PlayerRespawnEvent.class, EventPriority.NORMAL, false, this::respawn);
        events.on(PlayerSwapHandItemsEvent.class, EventPriority.NORMAL, false, this::swap);
        events.on(PlayerDropItemEvent.class, EventPriority.NORMAL, false, this::drop);
        events.on(EntityPickupItemEvent.class, EventPriority.NORMAL, false, this::pickup);
        events.on(PlayerPickupArrowEvent.class, EventPriority.NORMAL, false, this::arrow);
        events.on(FoodLevelChangeEvent.class, EventPriority.NORMAL, false, this::food);
        events.on(InventoryClickEvent.class, EventPriority.NORMAL, false, this::inventory);
        events.on(InventoryDragEvent.class, EventPriority.NORMAL, false, this::drag);
        events.on(BlockPlaceEvent.class, EventPriority.NORMAL, false, this::place);
        events.on(BlockBreakEvent.class, EventPriority.NORMAL, false, this::blockBreak);
        events.on(PlayerBucketEmptyEvent.class, EventPriority.NORMAL, false, this::bucket);
        events.on(PlayerBucketFillEvent.class, EventPriority.NORMAL, false, this::bucketFill);
        events.on(BlockFormEvent.class, EventPriority.HIGHEST, true, this::iceForm);
        events.on(BlockFadeEvent.class, EventPriority.HIGHEST, true, this::iceFade);
        events.onMove(EventPriority.LOW, this::handleRoutedPlayerMoveLow);
    }
}
