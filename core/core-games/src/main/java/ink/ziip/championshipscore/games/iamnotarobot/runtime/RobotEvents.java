package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import ink.ziip.championshipscore.core.game.event.EventScope;

import org.bukkit.entity.Entity;
import org.bukkit.entity.GlowItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;

final class RobotEvents {
    private final RobotSession session;

    public void chunkUnload(ChunkUnloadEvent event) {
        session.jointChunkUnloading(event.getChunk());
    }

    public void quit(PlayerQuitEvent event) {
        session.forgetMaps(event.getPlayer());
    }

    public void changeWorld(PlayerChangedWorldEvent event) {
        session.forgetMaps(event.getPlayer());
        session.worldChanged(event.getPlayer());
    }

    public void respawn(PlayerRespawnEvent event) {
        session.forgetMaps(event.getPlayer());
    }

    public void interact(PlayerInteractEvent event) {
        if (session.slot().notAreaPlayer(event.getPlayer())) return;
        if (event.getHand() == EquipmentSlot.HAND
                && event.getAction() == Action.RIGHT_CLICK_BLOCK
                && (session.interactPark(event.getPlayer(), event.getClickedBlock())
                        || session.interactJoint(
                                event.getPlayer(),
                                event.getClickedBlock(),
                                event.getBlockFace()))) {
            event.setCancelled(true);
            if (RobotProps.kind(event.getItem()) == RobotProps.Kind.JOINT_BLOCK)
                event.getPlayer().updateInventory();
            return;
        }
        if (event.getAction() == Action.LEFT_CLICK_BLOCK
                && session.beginDigJoint(event.getPlayer(), event.getClickedBlock())) {
            event.setUseInteractedBlock(Event.Result.ALLOW);
            event.setUseItemInHand(Event.Result.ALLOW);
            return;
        }
        if (event.getHand() == EquipmentSlot.HAND
                && (event.getAction() == Action.RIGHT_CLICK_BLOCK
                        || event.getAction() == Action.RIGHT_CLICK_AIR)
                && SliderStation.handle(event.getItem())) {
            event.setCancelled(true);
            session.releaseHandle(event.getPlayer());
            return;
        }
        if (event.getAction() == Action.LEFT_CLICK_BLOCK
                && session.canMine(event.getPlayer(), event.getClickedBlock())) return;
        if (event.getHand() == EquipmentSlot.HAND
                && event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            if (session.openWarehouse(event.getPlayer(), event.getClickedBlock())) {
                var warehouse = session.lane(event.getPlayer().getUniqueId()).warehouse();
                if (warehouse.openPrivateBarrel(event.getPlayer(), event.getClickedBlock())) {
                    event.setCancelled(true);
                    return;
                }
                event.setUseInteractedBlock(Event.Result.ALLOW);
                event.setUseItemInHand(Event.Result.DENY);
                return;
            }
            if (session.isWarehouseBlock(event.getPlayer(), event.getClickedBlock())) {
                event.getPlayer()
                        .sendActionBar(
                                ink.ziip.championshipscore.platform.bukkit.text.LegacyText
                                        .component(
                                                ink.ziip.championshipscore.core.config.message
                                                        .MessageConfig.codeText(
                                                        "games.IAmNotARobot.warehouse-wrong-role")));
            }
        }
        event.setCancelled(true);
        if (RobotProps.kind(event.getItem()) == RobotProps.Kind.JOINT_BLOCK)
            event.getPlayer().updateInventory();
    }

    public void onDrop(PlayerDropItemEvent e) {
        if (!session.slot().notAreaPlayer(e.getPlayer())
                && RobotProps.prop(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (!session.slot().notAreaPlayer(e.getPlayer())
                && (RobotProps.prop(e.getMainHandItem()) || RobotProps.prop(e.getOffHandItem())))
            e.setCancelled(true);
    }

    public void onBreak(BlockBreakEvent e) {
        session.breakBlock(e);
    }

    public void onOpen(InventoryOpenEvent e) {
        session.inventoryOpen(e);
    }

    public void onClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p
                && !session.slot().notAreaPlayer(p)
                && (RobotProps.prop(e.getCurrentItem())
                        || RobotProps.prop(e.getCursor())
                        || (e.getClick() == ClickType.SWAP_OFFHAND
                                && RobotProps.prop(p.getInventory().getItemInOffHand()))
                        || (e.getHotbarButton() >= 0
                                && RobotProps.prop(
                                        p.getInventory().getItem(e.getHotbarButton()))))) {
            e.setCancelled(true);
            return;
        }
        session.inventoryInteract(e);
    }

    public void onDrag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p
                && !session.slot().notAreaPlayer(p)
                && (RobotProps.prop(e.getOldCursor())
                        || e.getNewItems().values().stream().anyMatch(RobotProps::prop))) {
            e.setCancelled(true);
            return;
        }
        session.inventoryInteract(e);
    }

    public void onPlace(BlockPlaceEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())
                && RobotProps.prop(event.getItemInHand())) event.setCancelled(true);
    }

    private boolean holdingProp(Player player) {
        return !session.slot().notAreaPlayer(player)
                && (RobotProps.prop(player.getInventory().getItemInMainHand())
                        || RobotProps.prop(player.getInventory().getItemInOffHand()));
    }

    public void armorStand(PlayerArmorStandManipulateEvent event) {
        if (holdingProp(event.getPlayer())) event.setCancelled(true);
    }

    private boolean sliderFrame(Entity e) {
        return e instanceof GlowItemFrame && e.getPersistentDataContainer().has(SliderStation.KEY);
    }

    public void frameClick(PlayerInteractEntityEvent event) {
        if (holdingProp(event.getPlayer()) || sliderFrame(event.getRightClicked()))
            event.setCancelled(true);
    }

    public void frameClickAt(PlayerInteractAtEntityEvent event) {
        if (holdingProp(event.getPlayer()) || sliderFrame(event.getRightClicked()))
            event.setCancelled(true);
    }

    public void hangingBreak(HangingBreakEvent event) {
        if (sliderFrame(event.getEntity())) event.setCancelled(true);
    }

    public void damage(EntityDamageEvent event) {
        if (sliderFrame(event.getEntity())) event.setCancelled(true);
        if (event.getEntity() instanceof Player player && !session.slot().notAreaPlayer(player))
            event.setCancelled(true);
    }

    public void hunger(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && !session.slot().notAreaPlayer(player))
            event.setCancelled(true);
    }

    RobotEvents(RobotSession session) {
        this.session = session;
    }

    void open(EventScope events) {
        events.on(ChunkUnloadEvent.class, EventPriority.NORMAL, true, this::chunkUnload);
        events.on(PlayerQuitEvent.class, EventPriority.NORMAL, false, this::quit);
        events.on(PlayerChangedWorldEvent.class, EventPriority.NORMAL, false, this::changeWorld);
        events.on(PlayerRespawnEvent.class, EventPriority.NORMAL, false, this::respawn);
        events.on(PlayerInteractEvent.class, EventPriority.NORMAL, false, this::interact);
        events.on(PlayerDropItemEvent.class, EventPriority.NORMAL, false, this::onDrop);
        events.on(PlayerSwapHandItemsEvent.class, EventPriority.NORMAL, false, this::onSwap);
        events.on(BlockBreakEvent.class, EventPriority.NORMAL, true, this::onBreak);
        events.on(InventoryOpenEvent.class, EventPriority.NORMAL, true, this::onOpen);
        events.on(InventoryClickEvent.class, EventPriority.NORMAL, true, this::onClick);
        events.on(InventoryDragEvent.class, EventPriority.NORMAL, true, this::onDrag);
        events.on(BlockPlaceEvent.class, EventPriority.NORMAL, false, this::onPlace);
        events.on(
                PlayerArmorStandManipulateEvent.class,
                EventPriority.NORMAL,
                false,
                this::armorStand);
        events.on(PlayerInteractEntityEvent.class, EventPriority.NORMAL, false, this::frameClick);
        events.on(
                PlayerInteractAtEntityEvent.class, EventPriority.NORMAL, false, this::frameClickAt);
        events.on(HangingBreakEvent.class, EventPriority.NORMAL, false, this::hangingBreak);
        events.on(EntityDamageEvent.class, EventPriority.NORMAL, false, this::damage);
        events.on(FoodLevelChangeEvent.class, EventPriority.NORMAL, false, this::hunger);
    }
}
