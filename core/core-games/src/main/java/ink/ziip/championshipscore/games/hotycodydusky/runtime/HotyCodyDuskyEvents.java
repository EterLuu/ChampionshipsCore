package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent;

import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.games.hotycodydusky.mechanics.BasinLoot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;

import org.bukkit.Location;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.LingeringPotionSplashEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

public class HotyCodyDuskyEvents {
    private final HotyCodyDuskySession session;

    public void onPowderFall(EntityChangeBlockEvent event) {
        if (event.getEntity() instanceof FallingBlock
                && event.getTo().isAir()
                && event.getBlock().getType().name().endsWith("_CONCRETE_POWDER")
                && event.getBlock().getWorld().getName().equals(session.slot().getWorldName()))
            event.setCancelled(true);
    }

    public void onUse(PlayerInteractEvent event) {
        var run = session.terrain();
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        boolean right = event.getAction().isRightClick();
        if (run == null) {
            if (right
                    && session.hasHotbar(player)
                    && !BasinHotbar.toolSlot(player.getInventory().getHeldItemSlot()))
                event.setCancelled(true);
            return;
        }
        var items = session.basinItems();
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (!right && !event.getAction().isLeftClick()) return;
        if (run.recentlyClickedRope(player)) {
            event.setCancelled(true);
            return;
        }
        if (run.handleRope(player, null, right)) {
            event.setCancelled(true);
            return;
        }
        if (!right) {
            if (items != null
                    && !session.holdsFish(player)
                    && BasinHotbar.toolSlot(player.getInventory().getHeldItemSlot())
                    && BasinLoot.of(event.getItem()) == BasinLoot.SLIME
                    && items.tools.useSlime(player, null)) {
                event.setCancelled(true);
            }
            return;
        }
        int slot = player.getInventory().getHeldItemSlot();
        if (!BasinHotbar.toolSlot(slot)) {
            event.setCancelled(true);
            if (slot == BasinHotbar.SKILL_SLOT && session.holdsFish(player)) {
                if (player.isSneaking()) run.cycle(player);
                else run.activate(player);
            }
            return;
        }
        if ((items != null
                        && items.tools.use(
                                player,
                                event.getItem(),
                                event.getClickedBlock(),
                                event.getBlockFace()))
                || (player.getInventory().getItemInMainHand().getType().isAir()
                        && run.activate(player))) event.setCancelled(true);
    }

    public void onClick(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        var items = session.basinItems();
        var run = session.terrain();
        ItemStack held = event.getPlayer().getInventory().getItemInMainHand();
        BasinLoot heldKind = BasinLoot.of(held);
        if ((items != null
                        && (items.claim(event.getPlayer(), event.getRightClicked())
                                || items.tools.isDecoy(event.getRightClicked())
                                || items.tools.useKey(event.getPlayer(), event.getRightClicked())
                                || items.tools.useSlime(
                                        event.getPlayer(), event.getRightClicked())))
                || (run != null
                        && (run.pressLift(event.getPlayer(), event.getRightClicked())
                                || (event.getRightClicked()
                                                .getScoreboardTags()
                                                .contains("trap.quicksand.rope")
                                        && run.handleRope(
                                                event.getPlayer(), event.getRightClicked(), true))))
                || (items != null
                        && (heldKind == BasinLoot.VEST || heldKind == BasinLoot.TOTEM)
                        && items.tools.use(event.getPlayer(), held))) event.setCancelled(true);
    }

    public void onClickAt(PlayerInteractAtEntityEvent event) {
        onClick(event);
    }

    public void onPunch(PrePlayerAttackEntityEvent event) {
        var items = session.basinItems();
        var run = session.terrain();
        if ((items != null
                        && (items.claim(event.getPlayer(), event.getAttacked())
                                || items.tools.decoyHit(event.getPlayer(), event.getAttacked())
                                || (!session.holdsFish(event.getPlayer())
                                        && BasinHotbar.toolSlot(
                                                event.getPlayer().getInventory().getHeldItemSlot())
                                        && items.tools.useSlime(
                                                event.getPlayer(), event.getAttacked()))))
                || (run != null
                        && (run.pressLift(event.getPlayer(), event.getAttacked())
                                || (event.getAttacked()
                                                .getScoreboardTags()
                                                .contains("trap.quicksand.rope")
                                        && run.handleRope(
                                                event.getPlayer(), event.getAttacked(), false)))))
            event.setCancelled(true);
    }

    public void onThrow(PlayerLaunchProjectileEvent event) {
        Player p = event.getPlayer();
        BasinLoot kind = BasinLoot.of(event.getItemStack());
        if (session.slot().notAreaPlayer(p)
                || !(kind == BasinLoot.TRIDENT && event.getProjectile() instanceof Trident
                        || kind == BasinLoot.SMOKE
                                && event.getProjectile() instanceof ThrownPotion)) return;
        var items = session.basinItems();
        if (items == null
                || !session.canUseBasinItem(p)
                || (kind == BasinLoot.TRIDENT && !session.activeWave())) event.setCancelled(true);
        else items.tools.trackThrown(p, event.getProjectile(), kind);
    }

    public void onSmokeCloud(LingeringPotionSplashEvent event) {
        if (event.getEntity().getWorld().getName().equals(session.slot().getWorldName())
                && BasinLoot.of(event.getEntity().getItem()) == BasinLoot.SMOKE)
            event.setCancelled(true);
    }

    public void onChorusTeleport(PlayerTeleportEvent event) {
        Player p = event.getPlayer();
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                && !session.slot().notAreaPlayer(p)) {
            event.setCancelled(true);
            return;
        }
        if (event.getCause() != PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT
                || session.slot().notAreaPlayer(p)) return;
        var items = session.basinItems();
        if (items == null
                || !session.canUseBasinItem(p)
                || event.getTo() == null
                || !session.insideBasin(session.arenaOf(p.getUniqueId()), event.getTo())) {
            event.setCancelled(true);
            return;
        }
        if (items.tools.isJailed(p)) {
            items.tools.releasePrisonOnEscape(p, event.getTo());
        }
    }

    public void onConsume(PlayerItemConsumeEvent event) {
        Player p = event.getPlayer();
        var kind = BasinLoot.of(event.getItem());
        if ((kind != BasinLoot.BAIT
                        && kind != BasinLoot.MUSHROOM
                        && kind != BasinLoot.CHORUS
                        && kind != BasinLoot.HORN)
                || session.slot().notAreaPlayer(p)) return;
        var items = session.basinItems();
        if (items == null
                || event.getHand() != EquipmentSlot.HAND
                || !session.canUseBasinItem(p)
                || ((kind == BasinLoot.BAIT || kind == BasinLoot.HORN) && !session.activeWave()))
            event.setCancelled(true);
        else items.tools.finishConsumption(p, kind);
    }

    public void onShot(ProjectileHitEvent event) {
        var items = session.basinItems();
        if (items != null
                && items.tools.hit(
                        event.getEntity(),
                        event.getHitEntity(),
                        event.getHitBlock(),
                        event.getHitBlockFace())) event.setCancelled(true);
    }

    public void onSwap(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player) || !session.hasHotbar(player)) return;
        event.setCancelled(true);
        var run = session.terrain();
        if (run != null) {
            if (player.isSneaking()) run.cycle(player);
            else run.activate(player);
        }
    }

    public void onMove(PlayerMoveEvent event) {
        var p = event.getPlayer();
        if (session.stage() == GameStageEnum.PROGRESS
                && session.isGameplayParticipant(p)
                && event.getTo() != null
                && !session.belowCeiling(session.arenaOf(p.getUniqueId()), event.getTo())) {
            event.setCancelled(true);
            return;
        }
        var items = session.basinItems();
        if (items != null && event.hasChangedPosition() && items.tools.isJailed(event.getPlayer()))
            event.setCancelled(true);
    }

    public void onFoodLevelChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            event.setCancelled(true);
        }
    }

    public void onPlayerRegainHealth(EntityRegainHealthEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            event.setCancelled(true);
        }
    }

    private boolean canSort(Player p, InventoryType type) {
        return type == InventoryType.CRAFTING
                && session.isGameplayParticipant(p)
                && session.stage() == GameStageEnum.PROGRESS;
    }

    private static boolean lootOrEmpty(ItemStack stack) {
        return stack == null || stack.getType().isAir() || BasinLoot.of(stack) != null;
    }

    public void onPlayerInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player p) || session.slot().notAreaPlayer(p)) return;
        boolean allowed =
                canSort(p, event.getView().getTopInventory().getType())
                        && p.getInventory().equals(event.getClickedInventory())
                        && BasinHotbar.toolSlot(event.getSlot())
                        && lootOrEmpty(event.getCursor())
                        && lootOrEmpty(event.getCurrentItem())
                        && switch (event.getClick()) {
                            case LEFT, RIGHT -> true;
                            case NUMBER_KEY ->
                                    BasinHotbar.toolSlot(event.getHotbarButton())
                                            && lootOrEmpty(
                                                    p.getInventory()
                                                            .getItem(event.getHotbarButton()));
                            default -> false;
                        };
        if (!allowed) event.setCancelled(true);
    }

    public void onPlayerInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player p) || session.slot().notAreaPlayer(p)) return;
        var view = event.getView();
        if (!canSort(p, view.getTopInventory().getType())
                || !lootOrEmpty(event.getOldCursor())
                || event.getRawSlots().stream()
                        .anyMatch(
                                raw ->
                                        !p.getInventory().equals(view.getInventory(raw))
                                                || !BasinHotbar.toolSlot(view.convertSlot(raw))
                                                || !lootOrEmpty(view.getItem(raw))))
            event.setCancelled(true);
    }

    public void onLooseItem(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player p && !session.slot().notAreaPlayer(p))
            event.setCancelled(true);
    }

    public void onPlayerInventoryDrop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        event.setCancelled(true);
    }

    public void onDamage(EntityDamageEvent event) {
        var items = session.basinItems();
        if (event instanceof EntityDamageByEntityEvent hit
                && items != null
                && items.tools.isGameTrident(hit.getDamager())) {
            event.setCancelled(true);
            return;
        }
        if (!(event.getEntity() instanceof Player target) || session.slot().notAreaPlayer(target))
            return;
        GameStageEnum stage = session.stage();
        if (stage != GameStageEnum.PROGRESS) return;
        if (event instanceof EntityDamageByEntityEvent hit
                && hit.getDamager() instanceof Player from) {
            session.passFish(from, target);
        }
        event.setCancelled(true);
    }

    HotyCodyDuskyEvents(HotyCodyDuskySession session) {
        this.session = session;
    }

    void open(EventScope events) {
        events.on(EntityChangeBlockEvent.class, EventPriority.NORMAL, true, this::onPowderFall);
        events.on(PlayerInteractEvent.class, EventPriority.NORMAL, false, this::onUse);
        events.on(PlayerInteractEntityEvent.class, EventPriority.NORMAL, false, this::onClick);
        events.on(PlayerInteractAtEntityEvent.class, EventPriority.NORMAL, false, this::onClickAt);
        events.on(PrePlayerAttackEntityEvent.class, EventPriority.NORMAL, false, this::onPunch);
        events.on(PlayerLaunchProjectileEvent.class, EventPriority.NORMAL, true, this::onThrow);
        events.on(
                LingeringPotionSplashEvent.class, EventPriority.NORMAL, false, this::onSmokeCloud);
        events.on(PlayerTeleportEvent.class, EventPriority.NORMAL, true, this::onChorusTeleport);
        events.on(PlayerItemConsumeEvent.class, EventPriority.NORMAL, true, this::onConsume);
        events.on(ProjectileHitEvent.class, EventPriority.NORMAL, false, this::onShot);
        events.on(PlayerSwapHandItemsEvent.class, EventPriority.NORMAL, false, this::onSwap);
        events.on(PlayerMoveEvent.class, EventPriority.NORMAL, true, this::onMove);
        events.on(FoodLevelChangeEvent.class, EventPriority.LOWEST, false, this::onFoodLevelChange);
        events.on(
                EntityRegainHealthEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerRegainHealth);
        events.on(
                InventoryClickEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerInventoryClick);
        events.on(
                InventoryDragEvent.class, EventPriority.LOWEST, false, this::onPlayerInventoryDrag);
        events.on(EntityPickupItemEvent.class, EventPriority.NORMAL, true, this::onLooseItem);
        events.on(
                PlayerDropItemEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerInventoryDrop);
        events.on(EntityDamageEvent.class, EventPriority.HIGH, true, this::onDamage);
    }
}
