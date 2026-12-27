package ink.ziip.championshipscore.games.craftingfeast.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.junit.jupiter.api.Test;

import java.util.*;

class FeastAdmissionTest {
    @Test
    void failedLessonTeleportLeavesConnectionAndInventoryUntouched() {
        var player = mock(Player.class);
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var area = mock(CraftingFeastSession.class, RETURNS_DEEP_STUBS);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.isOnline()).thenReturn(true);
        when(area.lessonRunning()).thenReturn(true);
        when(plugin.isLoaded()).thenReturn(true);
        when(area.isGameplayParticipant(player)).thenReturn(true);
        var slot = area.slot();
        when(plugin.getGameManager().getBasePlayerArea(id)).thenAnswer(call -> slot);
        var lesson = new FeastLesson(plugin, area);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
            assertFalse(lesson.admit(player));
            verify(area).spawn(player);
            lesson.close();
            verify(player, never()).closeInventory();
            verify(player, never()).getInventory();
            verify(player, never()).setGameMode(any());
            verify(area, never()).equip(any());
        }
    }

    @Test
    void missingAndRejectedKitchenDestinationCannotGrantSurvival() throws Exception {
        var area = mock(CraftingFeastSession.class, RETURNS_DEEP_STUBS);
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        var team = mock(ChampionshipTeam.class);
        when(team.getMembers()).thenReturn(Set.of(id));
        var restaurant = mock(FeastRestaurant.class);
        set(restaurant, "team", team);
        set(area, "restaurants", List.of(restaurant));
        set(area, "slot", area.slot());
        when(player.getUniqueId()).thenReturn(id);
        when(area.isGameplayParticipant(player)).thenReturn(true);
        when(area.stage()).thenReturn(GameStageEnum.PROGRESS);
        doCallRealMethod().when(area).spawn(player);
        doCallRealMethod().when(area).restoreKitchenSpawn(player);
        when(restaurant.playerSpawn(id)).thenReturn(null);
        area.restoreKitchenSpawn(player);
        verify(player, never()).teleport(any(Location.class));
        var target = new Location(null, 0, 1, 2);
        when(restaurant.playerSpawn(id)).thenReturn(target);
        when(area.slot().getPreparationTeleportLocation(target)).thenReturn(target);
        area.restoreKitchenSpawn(player);
        verify(player).teleport(target);
        verify(player, never()).setGameMode(any());
        verify(area, never()).equip(player);
    }

    @Test
    void trashIsPrivateToEachOpeningAndDismissedAtLessonEnd() throws Exception {
        var area = mock(CraftingFeastSession.class);
        var cook = mock(Player.class);
        when(cook.getUniqueId()).thenReturn(UUID.randomUUID());
        when(area.canPlay(cook)).thenReturn(true);
        var block = mock(Block.class);
        when(block.getType()).thenReturn(Material.COMPOSTER);
        var kitchen = new FeastKitchen(area, 0);
        var other = new FeastKitchen(area, 0);
        set(kitchen, "open", true);
        set(other, "open", true);
        set(kitchen, "trashBins", new HashSet<>(Set.of(block)));
        var views = new ArrayList<Inventory>();
        when(cook.openInventory(any(Inventory.class)))
                .thenAnswer(
                        call -> {
                            Inventory top = call.getArgument(0);
                            assertTrue(kitchen.canUse(cook, top));
                            assertFalse(other.canUse(cook, top));
                            views.add(top);
                            return mock(InventoryView.class);
                        });
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(
                            () ->
                                    Bukkit.createInventory(
                                            any(InventoryHolder.class),
                                            eq(27),
                                            any(net.kyori.adventure.text.Component.class)))
                    .thenAnswer(
                            call -> {
                                InventoryHolder owner = call.getArgument(0);
                                var top = mock(Inventory.class);
                                when(top.getHolder()).thenReturn(owner);
                                when(top.getViewers()).thenReturn(List.of(cook));
                                return top;
                            });
            assertFalse(kitchen.interact(cook, block));
            var first = views.getFirst();
            var close = mock(InventoryCloseEvent.class);
            when(close.getInventory()).thenReturn(first);
            new CraftingFeastEvents(area).inventoryClose(close);
            verify(first).clear();
            assertFalse(kitchen.canUse(cook, first));

            assertFalse(kitchen.interact(cook, block));
            var second = views.getLast();
            assertNotSame(first, second);
            when(area.canPlay(cook)).thenReturn(false);
            assertFalse(kitchen.canUse(cook, second));
            kitchen.close();
            verify(cook).closeInventory();
            verify(second).clear();
            when(area.canPlay(cook)).thenReturn(true);
            assertFalse(kitchen.canUse(cook, second));
        }
    }

    @Test
    void issuedToolsCannotEnterAChestViewByClickSwapOrDrag() {
        var cook = mock(Player.class, RETURNS_DEEP_STUBS);
        var tool = mock(ItemStack.class);
        when(tool.getType()).thenReturn(Material.NETHERITE_AXE);
        when(tool.hasItemMeta()).thenReturn(true);
        when(cook.getInventory().getItem(2)).thenReturn(tool);
        when(cook.getInventory().getItemInOffHand()).thenReturn(tool);
        for (var type :
                List.of(
                        ClickType.LEFT,
                        ClickType.RIGHT,
                        ClickType.SHIFT_LEFT,
                        ClickType.SHIFT_RIGHT,
                        ClickType.NUMBER_KEY,
                        ClickType.SWAP_OFFHAND)) {
            var click = mock(InventoryClickEvent.class);
            when(click.getClick()).thenReturn(type);
            when(click.getHotbarButton()).thenReturn(2);
            when(click.isShiftClick()).thenReturn(type.isShiftClick());
            if (type.isShiftClick()) when(click.getCurrentItem()).thenReturn(tool);
            if (type == ClickType.LEFT || type == ClickType.RIGHT)
                when(click.getCursor()).thenReturn(tool);
            assertTrue(
                    CraftingFeastEvents.movesIssuedToolToTop(click, cook, !type.isShiftClick()),
                    type.name());
        }
        var drag = mock(InventoryDragEvent.class);
        when(drag.getOldCursor()).thenReturn(tool);
        assertTrue(CraftingFeastEvents.movesIssuedToolToTop(drag, true));
        assertFalse(CraftingFeastEvents.movesIssuedToolToTop(drag, false));
        when(tool.hasItemMeta()).thenReturn(false);
        assertFalse(CraftingFeastEvents.movesIssuedToolToTop(drag, true));
    }

    @Test
    void twoTeamsSharingKitchenCannotOpenOrClearEachOthersStorage() throws Exception {
        var area = mock(CraftingFeastSession.class);
        var player = mock(Player.class);
        when(area.canPlay(player)).thenReturn(true);
        var a = new FeastKitchen(area, 0);
        var b = new FeastKitchen(area, 0);
        var block = mock(Block.class);
        var inv = mock(Inventory.class);
        var owner = mock(FeastStation.class);
        when(inv.getHolder()).thenReturn(owner);
        set(a, "open", true);
        set(b, "open", true);
        set(a, "privateStations", new HashMap<>(Map.of(block, owner)));
        set(b, "privateStations", new HashMap<>(Map.of(block, mock(FeastStation.class))));
        assertTrue(a.canUse(player, inv));
        assertFalse(b.canUse(player, inv));
        b.close();
        verify(owner, never()).close();
        verify(inv, never()).clear();
    }
}
