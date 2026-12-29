package ink.ziip.championshipscore.games.frosthunter.runtime;

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.frosthunter.model.HuntRound;
import ink.ziip.championshipscore.games.frosthunter.presentation.HuntItems;

import io.papermc.paper.event.player.PlayerTrackEntityEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;

import java.util.*;

public final class FrostHunterEvents implements AutoCloseable {
    private final FrostHunterSession session;
    private final Map<UUID, UUID> arrows = new HashMap<>();

    FrostHunterEvents(FrostHunterSession session) {
        this.session = session;
    }

    /** These passive callbacks must also reach managed viewers excluded from action routes. */
    public static final class Viewers implements Listener {
        private final FrostHunterSession session;

        Viewers(FrostHunterSession session) {
            this.session = session;
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void world(PlayerChangedWorldEvent e) {
            session.refresh(e.getPlayer());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void join(PlayerJoinEvent e) {
            session.refresh(e.getPlayer());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void respawn(PlayerPostRespawnEvent e) {
            session.refresh(e.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void track(PlayerTrackEntityEvent e) {
        if (e.getEntity() instanceof Player other
                && session.member(e.getPlayer())
                && session.member(other)) session.field().outlines.refresh(e.getPlayer(), other);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void bow(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player shooter) || !session.member(shooter)) return;
        var round = session.round();
        if (round == null
                || !round.canShoot(shooter.getUniqueId())
                || e.getHand() != EquipmentSlot.HAND
                || !(e.getProjectile() instanceof Arrow arrow)) {
            e.setCancelled(true);
            return;
        }
        arrow.setPersistent(false);
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        arrows.put(arrow.getUniqueId(), shooter.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void hit(ProjectileHitEvent e) {
        var arrow = e.getEntity();
        var shooter = arrows.remove(arrow.getUniqueId());
        if (shooter == null) return;
        e.setCancelled(true);
        arrow.remove();
        var actor = Bukkit.getPlayer(shooter);
        if (actor == null
                || !session.member(actor)
                || !(e.getHitEntity() instanceof Player victim)
                || !session.member(victim)) return;
        victim.setArrowsInBody(0);
        var round = session.round();
        var action = round.arrowHit(arrow.getUniqueId(), shooter, victim.getUniqueId());
        if (action == HuntRound.Action.WRONG_TARGET) {
            actor.setCooldown(Material.BOW, (int) round.bowCooldown(shooter));
            session.field()
                    .signals
                    .hint(
                            actor,
                            MessageConfig.codeText("games.FrostHunter.wrong"),
                            session.clock().tick());
            actor.playSound(actor.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, .75f, .6f);
        } else if (action == HuntRound.Action.FROZEN) {
            session.field().freeze(victim);
            actor.playSound(actor.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, .7f, 1.25f);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void attack(PrePlayerAttackEntityEvent e) {
        var p = e.getPlayer();
        if (!session.member(p)) return;
        e.setCancelled(true);
        var round = session.round();
        if (round == null
                || !round.canAct(p.getUniqueId())
                || !(e.getAttacked() instanceof Player target)
                || !session.member(target)) return;
        var item = p.getInventory().getItemInMainHand();
        boolean pick = HuntItems.pick(item);
        if (!pick && !item.getType().isAir()) return;
        var id = p.getUniqueId();
        var result =
                pick ? round.pick(id, target.getUniqueId()) : round.melee(id, target.getUniqueId());
        var field = session.field();
        if (pick && (result == HuntRound.Action.THAWED || result == HuntRound.Action.ELIMINATED))
            p.setCooldown(Material.DIAMOND_PICKAXE, (int) round.pickCooldown(id));
        switch (result) {
            case THAWED ->
                    field.thaw(
                            target, round, session.clock().phase() == HuntTimeline.Phase.OVERTIME);
            case ELIMINATED -> session.checkCompletion();
            case COOLDOWN ->
                    field.signals.hint(
                            p,
                            MessageConfig.codeText("games.FrostHunter.cooldown"),
                            session.clock().tick());
            case ILLEGAL ->
                    field.signals.hint(
                            p,
                            MessageConfig.codeText("games.FrostHunter.illegal"),
                            session.clock().tick());
            default -> {}
        }
    }

    void move(PlayerMoveEvent e) {
        var p = e.getPlayer();
        var round = session.round();
        if (e instanceof PlayerTeleportEvent
                || !session.member(p)
                || round == null
                || !round.frozen(p.getUniqueId())) return;
        var from = e.getFrom();
        var to = e.getTo();
        if (from.getX() == to.getX() && from.getZ() == to.getZ() && to.getY() <= from.getY())
            return;
        var clamped = to.clone();
        clamped.setX(from.getX());
        clamped.setZ(from.getZ());
        clamped.setY(Math.min(to.getY(), from.getY()));
        e.setTo(clamped);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void damage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player victim && session.member(victim)) e.setCancelled(true);
        else if (e instanceof EntityDamageByEntityEvent by
                && by.getDamager() instanceof Player attacker
                && session.member(attacker)) e.setCancelled(true);
    }

    @EventHandler
    public void interact(PlayerInteractEvent e) {
        if (!session.member(e.getPlayer())) return;
        e.setUseInteractedBlock(Event.Result.DENY);
        if (e.getHand() != EquipmentSlot.HAND
                || e.getMaterial() != Material.BOW
                || session.round() == null
                || !session.round().canShoot(e.getPlayer().getUniqueId()))
            e.setUseItemInHand(Event.Result.DENY);
    }

    @EventHandler
    public void entity(PlayerInteractEntityEvent e) {
        if (session.member(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void atEntity(PlayerInteractAtEntityEvent e) {
        entity(e);
    }

    @EventHandler
    public void armorStand(PlayerArmorStandManipulateEvent e) {
        entity(e);
    }

    @EventHandler
    public void swap(PlayerSwapHandItemsEvent e) {
        if (session.member(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void drop(PlayerDropItemEvent e) {
        if (session.member(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void pickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && session.member(p)) e.setCancelled(true);
    }

    @EventHandler
    public void arrow(PlayerPickupArrowEvent e) {
        if (session.member(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void place(BlockPlaceEvent e) {
        if (session.member(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void destroy(BlockBreakEvent e) {
        if (session.member(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void click(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && session.member(p)) e.setCancelled(true);
    }

    @EventHandler
    public void drag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && session.member(p)) e.setCancelled(true);
    }

    @EventHandler
    public void open(InventoryOpenEvent e) {
        if (e.getPlayer() instanceof Player p && session.member(p)) e.setCancelled(true);
    }

    @EventHandler
    public void hunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && session.member(p)) e.setCancelled(true);
    }

    void clear(Player player) {
        arrows.entrySet()
                .removeIf(
                        entry -> {
                            if (!entry.getValue().equals(player.getUniqueId())) return false;
                            remove(entry.getKey());
                            return true;
                        });
    }

    private static void remove(UUID id) {
        if (Bukkit.getEntity(id) instanceof Arrow arrow) arrow.remove();
    }

    @Override
    public void close() {
        arrows.keySet().forEach(FrostHunterEvents::remove);
        arrows.clear();
    }
}
