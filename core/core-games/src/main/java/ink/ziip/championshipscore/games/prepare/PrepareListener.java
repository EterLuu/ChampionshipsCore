package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.gui.MenuInventory;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.games.prepare.gui.AceRaceEquipmentGui;
import ink.ziip.championshipscore.games.prepare.gui.AceRaceRespawnPointBindingGui;
import ink.ziip.championshipscore.games.prepare.gui.AnvilInputGui;
import ink.ziip.championshipscore.games.prepare.gui.AreaListGui;
import ink.ziip.championshipscore.games.prepare.gui.BuildMartMaterialZoneGui;
import ink.ziip.championshipscore.games.prepare.gui.CountdownBlockDisappearanceGui;
import ink.ziip.championshipscore.games.prepare.gui.GameStudioHubGui;
import ink.ziip.championshipscore.games.prepare.gui.ListStepGui;
import ink.ziip.championshipscore.games.prepare.gui.RiptideCourseEditorGui;
import ink.ziip.championshipscore.games.prepare.gui.StudioInspectorGui;
import ink.ziip.championshipscore.games.prepare.gui.TGTTOSAreaTypeGui;
import ink.ziip.championshipscore.games.prepare.step.AceRaceRespawnPointListStep;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import io.papermc.paper.event.player.PlayerPickItemEvent;

import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/** Routes Studio menus and gestures. Only an active point brush borrows an inventory slot. */
public class PrepareListener extends BaseListener {
    private final PrepareSessionManager manager;

    public PrepareListener(RuntimePlugin plugin, PrepareSessionManager manager) {
        super(plugin);
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSourcePlace(org.bukkit.event.block.BlockPlaceEvent event) {
        sourceChanged(event.getPlayer(), event.getBlockPlaced());
        if (event instanceof org.bukkit.event.block.BlockMultiPlaceEvent multi)
            for (var state : multi.getReplacedBlockStates())
                sourceChanged(event.getPlayer(), state.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSourceBreak(org.bukkit.event.block.BlockBreakEvent event) {
        sourceChanged(event.getPlayer(), event.getBlock());
    }

    private void sourceChanged(Player player, org.bukkit.block.Block block) {
        var session = manager.getSession(player);
        if (session == null && EphemeralWorldClone.edit(block.getWorld().getName()))
            session = manager.visits().builder(player);
        if (session != null
                && session.getTarget() instanceof TemplateEditorTarget target
                && target.owns(block.getWorld()))
            session.sourceChanged(block.getLocation().toVector());
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        if (manager.getPlugin().getAnvilInputMenu().owns(top)) {
            event.setCancelled(true);
            return;
        }
        InventoryHolder holder = top.getHolder();
        if (holder instanceof MenuInventory && MenuInventory.clickedPlayer(event) == null) return;

        if (holder
                instanceof
                ink.ziip.championshipscore.games.prepare.gui.BuildMartBlueprintGui.Holder h) {
            ink.ziip.championshipscore.games.prepare.gui.BuildMartBlueprintGui.handleClick(
                    manager, event, player, h);
            return;
        }

        if (holder instanceof RiptideCourseEditorGui.Holder h) {
            RiptideCourseEditorGui.handleClick(manager, event, player, h);
            return;
        }

        if (holder instanceof GameStudioHubGui.Holder h) {
            GameStudioHubGui.handleClick(manager, event, player, h);
            return;
        }
        if (holder instanceof AreaListGui.Holder h) {
            AreaListGui.handleClick(manager, event, player, h);
            return;
        }
        if (holder instanceof ListStepGui.Holder h) {
            ListStepGui.handleClick(manager, event, player, h);
            return;
        }
        if (holder instanceof ListStepGui.EntryHolder h) {
            ListStepGui.handleEntryClick(manager, event, player, h);
            return;
        }
        if (holder instanceof ListStepGui.EditHolder h) {
            ListStepGui.handleEditClick(manager, event, player, h);
            return;
        }
        if (holder instanceof AceRaceEquipmentGui.Holder h) {
            AceRaceEquipmentGui.handleClick(manager, event, player, h);
            return;
        }
        if (holder instanceof AceRaceRespawnPointBindingGui.Holder h) {
            AceRaceRespawnPointBindingGui.handleClick(manager, event, player, h);
            return;
        }
        if (holder instanceof TGTTOSAreaTypeGui.Holder h) {
            TGTTOSAreaTypeGui.handleClick(manager, event, player, h);
            return;
        }
        if (holder instanceof CountdownBlockDisappearanceGui.Holder h) {
            CountdownBlockDisappearanceGui.handleClick(manager, event, player, h);
            return;
        }
        if (holder instanceof BuildMartMaterialZoneGui.Holder h) {
            BuildMartMaterialZoneGui.handleClick(manager, event, player, h);
            return;
        }
        if (holder instanceof StudioInspectorGui h) {
            h.handleClick(manager, event, player);
            return;
        }

        PrepareSession session = manager.getSession(player);
        if (session == null) return;
        if (session.pointBrush() != null
                && (StudioPointBrush.matches(event.getCurrentItem())
                        || StudioPointBrush.matches(event.getCursor())
                        || event.getHotbarButton() == session.pointBrush().slot()
                        || event.getClickedInventory() == player.getInventory()
                                && event.getSlot() == session.pointBrush().slot())) {
            event.setCancelled(true);
            finishAfterEvent(player, session);
        }
    }

    // A cancelled drop puts the rod back after handlers run. Restore only after that transaction.
    private void finishAfterEvent(Player player, PrepareSession session) {
        var brush = session.pointBrush();
        plugin.getServer()
                .getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (manager.currentConnection(player, session)
                                    && brush == session.pointBrush())
                                StudioPointBrush.finish(manager, player, session, true);
                        });
    }

    @EventHandler
    public void onSwapHand(PlayerSwapHandItemsEvent event) {
        var player = event.getPlayer();
        var session = manager.getSession(player);
        if (session == null) return;
        if (player.isSneaking()) {
            event.setCancelled(true);
            if (session.pointBrush() != null)
                StudioPointBrush.finish(manager, player, session, true);
            else manager.openStudio(player);
        } else if (session.pointBrush() != null
                && session.pointBrush().slot() == player.getInventory().getHeldItemSlot())
            event.setCancelled(true);
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (manager.getPlugin().getAnvilInputMenu().owns(event.getView().getTopInventory())) {
            event.setCancelled(true);
            return;
        }
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof MenuInventory) {
            event.setCancelled(true);
            return;
        }
        if (event.getWhoClicked() instanceof Player player) {
            var session = manager.getSession(player);
            if (session != null
                    && session.pointBrush() != null
                    && event.getRawSlots().stream()
                            .anyMatch(
                                    raw ->
                                            event.getView().getInventory(raw)
                                                            == player.getInventory()
                                                    && event.getView().convertSlot(raw)
                                                            == session.pointBrush().slot()))
                event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        PrepareSession session = manager.getSession(player);
        if (session == null) return;
        var workshop = session.getBlueprintWorkshop();
        if (workshop != null
                && event.getAction() == Action.RIGHT_CLICK_BLOCK
                && event.getClickedBlock() != null
                && workshop.isButton(event.getClickedBlock().getLocation())) {
            event.setCancelled(true);
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            if (event.getHand() == EquipmentSlot.HAND) workshop.submit(player);
            return;
        }
        ItemStack item = event.getItem();
        if (item == null || !PrepareKeys.isPrepareItem(item)) {
            if (workshop != null
                    && event.getClickedBlock() != null
                    && (workshop.isBusy()
                            || !workshop.contains(event.getClickedBlock().getLocation()))) {
                event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
                if (workshop.isBusy()) event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            }
            return;
        }
        Action action = event.getAction();
        boolean right = action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK;
        if (session.pointBrush() != null
                && StudioPointBrush.matches(item)
                && event.getHand() == EquipmentSlot.HAND
                && (right
                        || action == Action.LEFT_CLICK_AIR
                        || action == Action.LEFT_CLICK_BLOCK)) {
            event.setCancelled(true);
            if (player.hasPermission("cc.admin")
                    && manager.currentConnection(player, session)
                    && session.correctWorld(player)
                    && session.getFlow().canEdit(manager, player, session))
                session.pointBrush().capture(player, session, right);
        } else if (right && StudioWorkbench.COMPASS.equals(PrepareKeys.actionOf(item))) {
            event.setCancelled(true);
            if (player.isSneaking()) manager.saveEditor(player, false);
            else manager.openStudio(player);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        var session = manager.getSession(player);
        if (session != null
                && session.pointBrush() != null
                && StudioPointBrush.matches(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
            finishAfterEvent(player, session);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onWorkshopPlace(org.bukkit.event.block.BlockPlaceEvent event) {
        PrepareSession session = manager.getSession(event.getPlayer());
        if (session == null || session.getBlueprintWorkshop() == null) return;
        var workshop = session.getBlueprintWorkshop();
        if (workshop.isBusy() || !workshop.contains(event.getBlock().getLocation()))
            event.setCancelled(true);
        if (event instanceof org.bukkit.event.block.BlockMultiPlaceEvent multi
                && multi.getReplacedBlockStates().stream()
                        .anyMatch(state -> !workshop.contains(state.getLocation()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onWorkshopBreak(org.bukkit.event.block.BlockBreakEvent event) {
        PrepareSession session = manager.getSession(event.getPlayer());
        if (session == null) return;
        if (session.pointBrush() != null
                && StudioPointBrush.matches(event.getPlayer().getInventory().getItemInMainHand()))
            event.setCancelled(true);
        var workshop = session.getBlueprintWorkshop();
        if (workshop != null
                && (workshop.isBusy() || !workshop.contains(event.getBlock().getLocation())))
            event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onWorkshopBucketEmpty(org.bukkit.event.player.PlayerBucketEmptyEvent event) {
        checkWorkshopBucket(event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onWorkshopBucketFill(org.bukkit.event.player.PlayerBucketFillEvent event) {
        checkWorkshopBucket(event);
    }

    private void checkWorkshopBucket(org.bukkit.event.player.PlayerBucketEvent event) {
        PrepareSession session = manager.getSession(event.getPlayer());
        if (session == null || session.getBlueprintWorkshop() == null) return;
        var workshop = session.getBlueprintWorkshop();
        if (workshop.isBusy() || !workshop.contains(event.getBlock().getLocation()))
            event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onWorkshopFluid(org.bukkit.event.block.BlockFromToEvent event) {
        if (manager.blocksFluid(event.getBlock().getLocation(), event.getToBlock().getLocation()))
            event.setCancelled(true);
    }

    @EventHandler
    public void onCreativePickItem(PlayerPickItemEvent event) {
        var session = manager.getSession(event.getPlayer());
        if (session != null
                && session.pointBrush() != null
                && event.getTargetSlot() == session.pointBrush().slot()) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.HIGHEST)
    public void onTeleport(org.bukkit.event.player.PlayerTeleportEvent event) {
        var destination = event.getTo();
        if (destination == null || destination.getWorld() == null) return;
        String name = destination.getWorld().getName();
        if (EphemeralWorldClone.edit(name)) {
            if (!manager.visits().mayEnter(event.getPlayer(), destination.getWorld()))
                event.setCancelled(true);
        } else if (EphemeralWorldClone.runtime(name)
                && manager.isEditing(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent event) {
        manager.visits().arrived(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        AnvilInputGui.close(manager, event.getPlayer());
        manager.disconnect(event.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        manager.restorePendingSnapshot(event.getPlayer());
        manager.visits().reconnect(event.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        if (manager.isEditing(event.getEntity().getUniqueId())) {
            event.setKeepInventory(true);
            event.getDrops().clear();
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void protectPreview(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof EnderCrystal crystal)) return;
        var races = plugin.getGameManager().manager(GameModule.ACE_RACE);
        if (races != null && races.getEditor().ownsMarker(crystal)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void editPreview(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof EnderCrystal crystal)) return;
        var player = event.getPlayer();
        var session = manager.getSession(player);
        if (session == null
                || session.getGameType() != GameTypeEnum.AceRace
                || !manager.currentConnection(player, session)) return;
        var races = plugin.getGameManager().manager(GameModule.ACE_RACE);
        int index =
                races.getEditor()
                        .preview(races.getArea(session.getAreaName()))
                        .map(preview -> preview.markerIndex(player, crystal))
                        .orElse(-1);
        if (index < 0) return;
        event.setCancelled(true);
        ListStepGui.openEdit(player, session, new AceRaceRespawnPointListStep(), index);
    }
}
