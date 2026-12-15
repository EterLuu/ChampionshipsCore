package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.message.ConfiguredGui;
import ink.ziip.championshipscore.core.gui.AnvilInputMenu;
import ink.ziip.championshipscore.games.prepare.gui.ListStepGui;
import ink.ziip.championshipscore.support.TestPlugin;

import io.papermc.paper.event.player.PlayerPickItemEvent;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.*;

import java.util.List;

class StudioWorkbenchTest {
    private final PrepareSessionManager manager = mock(PrepareSessionManager.class);
    private final Player player = mock(Player.class);
    private final PlayerInventory inv = mock(PlayerInventory.class);
    private PrepareSession session;
    private PrepareListener listener;

    @BeforeEach
    void setup() throws Exception {
        session = allocate(PrepareSession.class);
        var plugin = allocate(TestPlugin.class);
        set(plugin, "anvilInputMenu", mock(AnvilInputMenu.class));
        when(manager.getPlugin()).thenReturn(plugin);
        when(manager.getSession(player)).thenReturn(session);
        when(manager.currentConnection(player, session)).thenReturn(true);
        when(player.getInventory()).thenReturn(inv);
        listener = new PrepareListener(plugin, manager);
    }

    @Test
    void initialInventoryHasJustAnUntaggedAxeAndTheConfiguredCompass() {
        try (var items =
                        mockConstruction(
                                ItemStack.class,
                                (item, ctx) ->
                                        when(item.getType())
                                                .thenReturn(
                                                        (Material) ctx.arguments().getFirst()));
                var gui = mockStatic(ConfiguredGui.class);
                var keys = mockStatic(PrepareKeys.class)) {
            gui.when(
                            () ->
                                    ConfiguredGui.item(
                                            endsWith("items.studio-hub"),
                                            isNull(),
                                            anyMap(),
                                            any(ItemStack.class)))
                    .thenAnswer(call -> call.getArgument(3));
            StudioWorkbench.apply(player);
            verify(inv).clear();
            verify(inv, times(2)).setItem(anyInt(), any());
            var axe = items.constructed().getFirst();
            var compass = items.constructed().getLast();
            assertEquals(Material.WOODEN_AXE, axe.getType());
            assertEquals(Material.COMPASS, compass.getType());
            verify(inv).setItem(0, axe);
            verify(inv).setItem(8, compass);
            keys.verify(() -> PrepareKeys.setAction(compass, "studio-hub"));
            keys.verifyNoMoreInteractions();
        }
    }

    @Test
    void mainHandCapturesAndUndoesOnlyTheTailAndQRestoresAfterDropCancellation() throws Exception {
        var step = mock(PrepareStep.class);
        when(step.key()).thenReturn("points");
        when(step.captureType()).thenReturn(StepCaptureType.LIST);
        when(step.listCount(session)).thenReturn(2, 3, 3, 2, 0, 0);
        set(session, "steps", List.of(step));
        var flow = mock(PrepareFlowDefinition.class);
        set(session, "flow", flow);
        when(flow.isInCorrectWorld(player, null)).thenReturn(true);
        when(flow.canEdit(manager, player, session)).thenReturn(true);
        when(player.hasPermission("cc.admin")).thenReturn(true);
        var location = new Location(null, 1, 64, 7);
        when(player.getLocation()).thenReturn(location);
        var stashed = mock(ItemStack.class);
        var rod = mock(ItemStack.class);
        when(inv.getItem(3)).thenReturn(rod);
        session.activatePointBrush(step, 3, stashed);
        var event = mock(PlayerInteractEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getItem()).thenReturn(rod);
        when(event.getHand()).thenReturn(EquipmentSlot.HAND);
        when(event.getAction())
                .thenReturn(
                        Action.RIGHT_CLICK_BLOCK, Action.LEFT_CLICK_BLOCK, Action.LEFT_CLICK_AIR);
        var scheduler = mock(BukkitScheduler.class);
        var server = mock(org.bukkit.Server.class);
        when(server.getScheduler()).thenReturn(scheduler);
        set(manager.getPlugin(), "server", server);
        try (var keys = mockStatic(PrepareKeys.class);
                var gui = mockStatic(ListStepGui.class)) {
            keys.when(() -> PrepareKeys.actionOf(rod)).thenReturn("point-brush");
            keys.when(() -> PrepareKeys.isPrepareItem(rod)).thenReturn(true);
            listener.onInteract(event);
            listener.onInteract(event);
            listener.onInteract(event);
            verify(event, times(3)).setCancelled(true);
            verify(step).listAdd(session, player);
            verify(step).listRemove(session, player, 2);
            verify(step, never()).listRemove(session, player, -1);
            verify(player).spawnParticle(Particle.HAPPY_VILLAGER, location, 6, 0.18, 0.2, 0.18, 0);
            verify(player, times(3)).sendActionBar(any(net.kyori.adventure.text.Component.class));
            var drop = mock(PlayerDropItemEvent.class);
            var item = mock(org.bukkit.entity.Item.class);
            when(drop.getPlayer()).thenReturn(player);
            when(drop.getItemDrop()).thenReturn(item);
            when(item.getItemStack()).thenReturn(rod);
            listener.onDrop(drop);
            verify(drop).setCancelled(true);
            verify(inv, never()).setItem(3, stashed);
            var callback = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(manager.getPlugin()), callback.capture());
            callback.getValue().run();
            verify(inv).setItem(3, stashed);
            assertNull(session.pointBrush());
            gui.verify(() -> ListStepGui.open(manager, player, session, step));
        }
    }

    @Test
    void toolOnlyReplenishesMissingItemsIntoFreeSlots() {
        var template = mock(PrepareSession.class);
        when(template.sandbox()).thenReturn(true);
        var axe = mock(ItemStack.class);
        var compass = mock(ItemStack.class);
        when(axe.getType()).thenReturn(Material.WOODEN_AXE);
        when(inv.getContents()).thenReturn(new ItemStack[] {axe}, new ItemStack[] {axe, compass});
        when(inv.firstEmpty()).thenReturn(5, 7);
        try (var tools = mockStatic(StudioWorkbench.class, CALLS_REAL_METHODS);
                var keys = mockStatic(PrepareKeys.class);
                var items = mockConstruction(ItemStack.class);
                var gui = mockStatic(ConfiguredGui.class)) {
            gui.when(
                            () ->
                                    ConfiguredGui.item(
                                            endsWith("items.studio-hub"),
                                            isNull(),
                                            anyMap(),
                                            any(ItemStack.class)))
                    .thenReturn(compass);
            keys.when(() -> PrepareKeys.actionOf(compass)).thenReturn("studio-hub");
            StudioWorkbench.replenish(player, template);
            StudioWorkbench.replenish(player, template);
            verify(inv).setItem(5, compass);
            verify(inv, times(1)).setItem(anyInt(), any());
        }
    }

    @Test
    void freeBuildLeavesEverySlotMovableAndSneakSwapAlwaysOpensStudio() {
        var view = mock(InventoryView.class);
        var top = mock(Inventory.class);
        when(view.getTopInventory()).thenReturn(top);
        var click = mock(InventoryClickEvent.class);
        when(click.getWhoClicked()).thenReturn(player);
        when(click.getView()).thenReturn(view);
        when(click.getClickedInventory()).thenReturn(inv);
        var pick = mock(PlayerPickItemEvent.class);
        when(pick.getPlayer()).thenReturn(player);
        for (int i = 0; i < 9; i++) {
            when(click.getSlot()).thenReturn(i);
            when(pick.getTargetSlot()).thenReturn(i);
            listener.onInventoryClick(click);
            listener.onCreativePickItem(pick);
        }
        verify(click, never()).setCancelled(true);
        verify(pick, never()).setCancelled(true);
        var drag = mock(InventoryDragEvent.class);
        when(drag.getWhoClicked()).thenReturn(player);
        when(drag.getView()).thenReturn(view);
        listener.onInventoryDrag(drag);
        verify(drag, never()).setCancelled(true);
        var drop = mock(PlayerDropItemEvent.class);
        when(drop.getPlayer()).thenReturn(player);
        listener.onDrop(drop);
        verify(drop, never()).setCancelled(true);
        var swap = new PlayerSwapHandItemsEvent(player, null, null);
        listener.onSwapHand(swap);
        assertFalse(swap.isCancelled());
        when(player.isSneaking()).thenReturn(true);
        listener.onSwapHand(swap);
        assertTrue(swap.isCancelled());
        verify(manager).openStudio(player);
    }

    @Test
    void compassOnlyHandlesRightClickAndNeverOverwritesAFullInventory() {
        var item = mock(ItemStack.class);
        var event = mock(PlayerInteractEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getItem()).thenReturn(item);
        try (var keys = mockStatic(PrepareKeys.class)) {
            keys.when(() -> PrepareKeys.isPrepareItem(item)).thenReturn(true);
            keys.when(() -> PrepareKeys.actionOf(item)).thenReturn("studio-hub");
            when(event.getAction())
                    .thenReturn(
                            Action.LEFT_CLICK_AIR,
                            Action.RIGHT_CLICK_BLOCK,
                            Action.RIGHT_CLICK_AIR);
            listener.onInteract(event);
            verify(event, never()).setCancelled(true);
            listener.onInteract(event);
            verify(manager).openStudio(player);
            when(player.isSneaking()).thenReturn(true);
            listener.onInteract(event);
            verify(manager).saveEditor(player, false);
            verify(event, times(2)).setCancelled(true);
            when(inv.firstEmpty()).thenReturn(-1);
            when(inv.getContents()).thenReturn(new ItemStack[41]);
            StudioWorkbench.replenish(player, session);
            verify(inv, never()).setItem(anyInt(), any());
        }
    }

    @Test
    void brushBorrowsOnlyHeldSlotAndSneakSwapReturnsToSameList() throws Exception {
        var step = mock(PrepareStep.class);
        when(step.key()).thenReturn("points");
        when(step.captureType()).thenReturn(StepCaptureType.LIST);
        set(session, "steps", List.of(step));
        var original = mock(ItemStack.class);
        var rod = mock(ItemStack.class);
        when(rod.getType()).thenReturn(Material.BLAZE_ROD);
        when(inv.getHeldItemSlot()).thenReturn(6);
        when(inv.getItem(6)).thenReturn(original, rod);
        try (var tools = mockStatic(StudioWorkbench.class);
                var keys = mockStatic(PrepareKeys.class);
                var gui = mockStatic(ListStepGui.class)) {
            tools.when(() -> StudioWorkbench.tool("point-brush", Material.BLAZE_ROD))
                    .thenReturn(rod);
            keys.when(() -> PrepareKeys.actionOf(rod)).thenReturn("point-brush");
            StudioPointBrush.start(player, session, step);
            assertSame(original, session.pointBrush().stashed());
            verify(inv).setItem(6, rod);
            when(player.isSneaking()).thenReturn(true);
            var swap = new PlayerSwapHandItemsEvent(player, null, null);
            listener.onSwapHand(swap);
            assertTrue(swap.isCancelled());
            verify(inv).setItem(6, original);
            verify(inv, times(2)).setItem(anyInt(), any());
            assertNull(session.pointBrush());
            gui.verify(() -> ListStepGui.open(manager, player, session, step));
        }
    }
}
