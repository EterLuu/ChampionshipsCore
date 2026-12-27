package ink.ziip.championshipscore.games.craftingfeast.runtime;

import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

public final class CraftingFeastEvents {
    private final CraftingFeastSession session;

    public void advancement(PlayerAdvancementDoneEvent event) {
        if (session.managesRecipeBook(event.getPlayer())) event.message(null);
    }

    public void customerPath(com.destroystokyo.paper.event.entity.EntityPathfindEvent event) {
        if (session.owns(event.getEntity()) && !session.allowsCustomerPath(event.getEntity()))
            event.setCancelled(true);
    }

    // Special guests keep their natural mob behaviour otherwise; none of it may leak into play.
    public void customerTarget(EntityTargetEvent event) {
        if (session.owns(event.getEntity())) event.setCancelled(true);
    }

    public void customerPotion(EntityPotionEffectEvent event) {
        if (session.owns(event.getEntity())
                && event.getAction() != EntityPotionEffectEvent.Action.REMOVED
                && event.getAction() != EntityPotionEffectEvent.Action.CLEARED)
            event.setCancelled(true);
    }

    public void customerTrail(EntityBlockFormEvent event) {
        if (session.owns(event.getEntity())) event.setCancelled(true);
    }

    public void customerProjectile(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof org.bukkit.entity.Entity shooter
                && session.owns(shooter)) event.setCancelled(true);
    }

    public void customerPickup(EntityPickupItemEvent event) {
        if (session.owns(event.getEntity())) event.setCancelled(true);
    }

    public void interact(PlayerInteractEvent event) {
        if (session.slot().notAreaPlayer(event.getPlayer())) return;
        // Paper aborts block breaking when the left-click interaction is cancelled, so the
        // player's own resource blocks must stay minable; BlockBreakEvent then harvests them.
        if (event.getAction() == Action.LEFT_CLICK_BLOCK
                && session.canHarvest(event.getPlayer(), event.getClickedBlock())) return;
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND
                && event.getAction() == Action.RIGHT_CLICK_BLOCK
                && session.interact(event.getPlayer(), event.getClickedBlock())) {
            event.setUseInteractedBlock(Event.Result.ALLOW);
            event.setUseItemInHand(Event.Result.DENY);
        }
    }

    public void entity(PlayerInteractEntityEvent event) {
        if (!session.owns(event.getRightClicked())) return;
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND)
            session.serve(event.getPlayer(), event.getRightClicked());
    }

    public void damage(EntityDamageEvent event) {
        if (session.owns(event.getEntity())
                || event.getEntity() instanceof Player player
                        && !session.slot().notAreaPlayer(player)) event.setCancelled(true);
    }

    public void hunger(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && !session.slot().notAreaPlayer(player))
            event.setCancelled(true);
    }

    public void place(BlockPlaceEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())) event.setCancelled(true);
    }

    public void breakBlock(BlockBreakEvent event) {
        if (session.slot().notAreaPlayer(event.getPlayer())) return;
        boolean allowed = !event.isCancelled();
        event.setCancelled(true);
        if (allowed) session.harvest(event.getPlayer(), event.getBlock());
    }

    public void inventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player
                && !session.slot().notAreaPlayer(player)
                && !session.canUseInventory(player, event.getInventory())) event.setCancelled(true);
    }

    public void inventoryClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof FeastKitchen.TrashInventory bin)
            bin.discard(session);
    }

    public void inventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
                || session.slot().notAreaPlayer(player)) return;
        if (event.getSlotType() == InventoryType.SlotType.ARMOR
                && (event.getSlot() == 39 || event.getSlot() == 36)) {
            event.setCancelled(true);
            return;
        }
        var top = event.getView().getTopInventory();
        if (!session.canUseInventory(player, top)) {
            event.setCancelled(true);
            return;
        }
        int raw = event.getRawSlot();
        boolean topSlot = raw >= 0 && raw < top.getSize();
        if (top.getType() != InventoryType.CRAFTING
                && movesIssuedToolToTop(event, player, topSlot)) {
            event.setCancelled(true);
            return;
        }
        // Supply icons are immutable. Clicks hand out 1x (left), 4x (right) or 16x (shift)
        // bundles; shift-clicking an empty bucket in the player's inventory recycles it cleanly.
        boolean crossing =
                event.isShiftClick()
                        || event.getClick() == ClickType.DOUBLE_CLICK
                        || event.getAction() == InventoryAction.COLLECT_TO_CURSOR;
        if (!topSlot
                && !event.isCancelled()
                && event.isShiftClick()
                && session.recycleSupplyBucket(player, top, event.getCurrentItem())) {
            event.setCurrentItem(null);
            event.setCancelled(true);
            return;
        }
        int batches =
                !topSlot || event.isCancelled()
                        ? 0
                        : switch (event.getClick()) {
                            case LEFT -> 1;
                            case RIGHT -> 4;
                            case SHIFT_LEFT, SHIFT_RIGHT -> 16;
                            default -> 0;
                        };
        int slot = batches > 0 ? raw : -1;
        if (session.supplyInventory(player, top, slot, batches) && (topSlot || crossing)) {
            event.setCancelled(true);
            return;
        }
    }

    public void inventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
                || session.slot().notAreaPlayer(player)) return;
        var top = event.getView().getTopInventory();
        boolean touchesTop = event.getRawSlots().stream().anyMatch(raw -> raw < top.getSize());
        if (!session.canUseInventory(player, top)
                || (top.getType() != InventoryType.CRAFTING
                        && movesIssuedToolToTop(event, touchesTop))
                || (session.supplyInventory(player, top, -1, 0) && touchesTop)) {
            event.setCancelled(true);
            return;
        }
    }

    private void observeShelf(org.bukkit.event.inventory.InventoryInteractEvent event) {
        if (event.getWhoClicked() instanceof Player player && !session.slot().notAreaPlayer(player))
            session.recordDeliverySlotTouch(player, event.getView().getTopInventory());
    }

    static boolean movesIssuedToolToTop(InventoryDragEvent event, boolean touchesTop) {
        return touchesTop && FeastRequest.isIssuedTool(event.getOldCursor());
    }

    static boolean movesIssuedToolToTop(InventoryClickEvent event, Player player, boolean topSlot) {
        if (!topSlot && event.isShiftClick())
            return FeastRequest.isIssuedTool(event.getCurrentItem());
        if (!topSlot) return false;
        if (FeastRequest.isIssuedTool(event.getCursor())) return true;
        if (event.getClick() == ClickType.NUMBER_KEY && event.getHotbarButton() >= 0) {
            ItemStack hotbar = player.getInventory().getItem(event.getHotbarButton());
            return FeastRequest.isIssuedTool(hotbar);
        }
        if (event.getClick() == ClickType.SWAP_OFFHAND)
            return FeastRequest.isIssuedTool(player.getInventory().getItemInOffHand());
        return false;
    }

    public void drop(PlayerDropItemEvent event) {
        if (session.slot().notAreaPlayer(event.getPlayer())) return;
        if (!session.canPlay(event.getPlayer())
                || FeastRequest.isIssuedTool(event.getItemDrop().getItemStack()))
            event.setCancelled(true);
    }

    public void pickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player
                && !session.slot().notAreaPlayer(player)
                && !session.canPlay(player)) event.setCancelled(true);
    }

    public void bucket(PlayerBucketEmptyEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())) event.setCancelled(true);
    }

    public void consume(PlayerItemConsumeEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())) event.setCancelled(true);
    }

    public void handleRoutedPlayerMoveNormal(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!session.slot().notAreaPlayer(player)
                && session.serving()
                && session.isGameplayParticipant(player)
                && !session.inside(player, event.getTo())) session.spawn(player);
    }

    CraftingFeastEvents(CraftingFeastSession session) {
        this.session = session;
    }

    void open(EventScope events) {
        events.on(
                PlayerAdvancementDoneEvent.class, EventPriority.HIGHEST, false, this::advancement);
        events.on(
                com.destroystokyo.paper.event.entity.EntityPathfindEvent.class,
                EventPriority.NORMAL,
                false,
                this::customerPath);
        events.on(EntityTargetEvent.class, EventPriority.NORMAL, false, this::customerTarget);
        events.on(EntityPotionEffectEvent.class, EventPriority.NORMAL, false, this::customerPotion);
        events.on(EntityBlockFormEvent.class, EventPriority.NORMAL, false, this::customerTrail);
        events.on(
                ProjectileLaunchEvent.class, EventPriority.NORMAL, false, this::customerProjectile);
        events.on(EntityPickupItemEvent.class, EventPriority.NORMAL, false, this::customerPickup);
        events.on(PlayerInteractEvent.class, EventPriority.NORMAL, false, this::interact);
        events.on(PlayerInteractEntityEvent.class, EventPriority.NORMAL, false, this::entity);
        events.on(EntityDamageEvent.class, EventPriority.NORMAL, false, this::damage);
        events.on(FoodLevelChangeEvent.class, EventPriority.NORMAL, false, this::hunger);
        events.on(BlockPlaceEvent.class, EventPriority.NORMAL, false, this::place);
        events.on(BlockBreakEvent.class, EventPriority.NORMAL, false, this::breakBlock);
        events.on(InventoryOpenEvent.class, EventPriority.NORMAL, false, this::inventoryOpen);
        events.on(InventoryCloseEvent.class, EventPriority.NORMAL, false, this::inventoryClose);
        events.on(InventoryClickEvent.class, EventPriority.NORMAL, false, this::inventoryClick);
        events.on(InventoryDragEvent.class, EventPriority.NORMAL, false, this::inventoryDrag);
        events.on(InventoryClickEvent.class, EventPriority.MONITOR, true, this::observeShelf);
        events.on(InventoryDragEvent.class, EventPriority.MONITOR, true, this::observeShelf);
        events.on(PlayerDropItemEvent.class, EventPriority.NORMAL, false, this::drop);
        events.on(EntityPickupItemEvent.class, EventPriority.NORMAL, false, this::pickup);
        events.on(PlayerBucketEmptyEvent.class, EventPriority.NORMAL, false, this::bucket);
        events.on(PlayerItemConsumeEvent.class, EventPriority.NORMAL, false, this::consume);
        events.onMove(EventPriority.NORMAL, this::handleRoutedPlayerMoveNormal);
    }
}
