package ink.ziip.championshipscore.games.frostbiteconquest.runtime;

import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;

public final class ConquestEvents {
    private final ConquestSession session;

    public ConquestEvents(ConquestSession session) {
        this.session = session;
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        var p = event.getPlayer();
        if (session.contains(p.getUniqueId()) || session.slot().isManagedSpectator(p)) {
            session.forgetAndPushMap(p);
        }
    }

    public void handleRoutedPlayerMoveLow(PlayerMoveEvent e) {
        if (e.getTo() != null && session.blockedMove(e.getPlayer(), e.getFrom(), e.getTo()))
            e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void damage(EntityDamageEvent e) {
        if (session.tacticalEntity(e.getEntity())) {
            e.setCancelled(true);
            return;
        }
        if (e.getEntity() instanceof Player target && session.member(target)) {
            e.setCancelled(true);
        } else if (e instanceof EntityDamageByEntityEvent by
                && by.getDamager() instanceof Player p
                && session.inventoryLocked(p)) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void melee(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) {
        if (session.tacticalEntity(e.getAttacked())) {
            session.hitTacticalEntity(e.getPlayer(), e.getAttacked());
            e.setCancelled(true);
            return;
        }
        if (!e.isCancelled()
                && e.getAttacked() instanceof Player target
                && session.member(target)
                && session.inventoryLocked(e.getPlayer())) {
            session.hit(e.getPlayer(), target);
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void interact(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !session.inventoryLocked(e.getPlayer())) return;
        if (e.getAction() == Action.LEFT_CLICK_BLOCK && e.getClickedBlock() != null) {
            if (session.tryHitSpawnfireBlock(e.getPlayer(), e.getClickedBlock())) {
                e.setCancelled(true);
                return;
            }
        }
        if (e.getAction().isRightClick()) {
            if (session.tryCrawlInteract(e.getPlayer())) {
                e.setCancelled(true);
                return;
            }
            if (session.useRangedSupply(e.getPlayer())) {
                e.setUseInteractedBlock(Event.Result.DENY);
                return;
            }
            session.use(e.getPlayer());
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void bow(EntityShootBowEvent e) {
        if (e.getEntity() instanceof Player p && session.inventoryLocked(p)) session.bowShot(e, p);
    }

    @EventHandler
    public void projectile(ProjectileHitEvent e) {
        if (!session.ownsShot(e.getEntity())) return;
        e.setCancelled(true);
        session.impact(e.getEntity(), e.getHitEntity());
    }

    @EventHandler
    public void firework(FireworkExplodeEvent e) {
        if (!session.ownsShot(e.getEntity())) return;
        e.setCancelled(true);
        session.impact(e.getEntity(), null);
    }

    @EventHandler
    public void entityInteract(PlayerInteractEntityEvent e) {
        if (session.tacticalEntity(e.getRightClicked())) e.setCancelled(true);
    }

    @EventHandler
    public void respawn(PlayerRespawnEvent e) {
        session.onRespawn(e);
    }

    @EventHandler
    public void drop(PlayerDropItemEvent e) {
        Player p = e.getPlayer();
        if (!session.inventoryLocked(p)) return;
        if (session.handleDrop(p, e.getItemDrop().getItemStack())) {
            e.getItemDrop().remove();
            return;
        }
        e.setCancelled(true);
    }

    @EventHandler
    public void swap(PlayerSwapHandItemsEvent e) {
        if (session.inventoryLocked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void hunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && session.inventoryLocked(p)) e.setCancelled(true);
    }

    @EventHandler
    public void drag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && session.inventoryLocked(p))
            e.setCancelled(true);
    }

    @EventHandler
    public void inventory(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && session.inventoryLocked(p))
            e.setCancelled(true);
    }
}
