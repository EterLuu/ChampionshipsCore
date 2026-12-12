package ink.ziip.championshipscore.api.game.frostbiteconquest.runtime;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseListener;

import lombok.Setter;

import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;

public final class ConquestHandler extends BaseListener {
    @Setter private ConquestArea area;

    public ConquestHandler(ChampionshipsCore plugin) {
        super(plugin);
    }

    @Override
    public void handleRoutedPlayerMoveLow(PlayerMoveEvent e) {
        if (e.getTo() != null && area.blockedMove(e.getPlayer(), e.getFrom(), e.getTo()))
            e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void damage(EntityDamageEvent e) {
        if (area.decoy(e.getEntity())) {
            e.setCancelled(true);
            return;
        }
        if (e.getEntity() instanceof Player target && area.member(target)) {
            e.setCancelled(true);
        } else if (e instanceof EntityDamageByEntityEvent by
                && by.getDamager() instanceof Player p
                && area.inventoryLocked(p)) e.setCancelled(true);
    }

    @EventHandler
    public void melee(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) {
        if (area.decoy(e.getAttacked())) {
            area.hitDecoy(e.getPlayer(), e.getAttacked());
            e.setCancelled(true);
            return;
        }
        if (!e.isCancelled()
                && e.getAttacked() instanceof Player target
                && area.member(target)
                && area.inventoryLocked(e.getPlayer())) {
            area.hit(e.getPlayer(), target);
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void interact(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !area.inventoryLocked(e.getPlayer())) return;
        if (e.getAction().isRightClick()) {
            if (area.useRangedSupply(e.getPlayer())) {
                e.setUseInteractedBlock(Event.Result.DENY);
                return;
            }
            area.use(e.getPlayer());
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void bow(EntityShootBowEvent e) {
        if (e.getEntity() instanceof Player p && area.inventoryLocked(p)) area.bowShot(e, p);
    }

    @EventHandler
    public void projectile(ProjectileHitEvent e) {
        if (!area.ownsShot(e.getEntity())) return;
        e.setCancelled(true);
        area.impact(e.getEntity(), e.getHitEntity());
    }

    @EventHandler
    public void firework(FireworkExplodeEvent e) {
        if (!area.ownsShot(e.getEntity())) return;
        e.setCancelled(true);
        area.impact(e.getEntity(), null);
    }

    @EventHandler
    public void mannequinInteract(PlayerInteractEntityEvent e) {
        if (area.decoy(e.getRightClicked())) e.setCancelled(true);
    }

    @EventHandler
    public void respawn(PlayerRespawnEvent e) {
        area.onRespawn(e);
    }

    @EventHandler
    public void drop(PlayerDropItemEvent e) {
        if (area.inventoryLocked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void swap(PlayerSwapHandItemsEvent e) {
        if (area.inventoryLocked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void hunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && area.inventoryLocked(p)) e.setCancelled(true);
    }

    @EventHandler
    public void drag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && area.inventoryLocked(p)) e.setCancelled(true);
    }

    @EventHandler
    public void inventory(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && area.inventoryLocked(p)) e.setCancelled(true);
    }
}
