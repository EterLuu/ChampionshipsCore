package ink.ziip.championshipscore.platform.bukkit.minehunt.mechanics;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.platform.bukkit.minehunt.MineHuntMatch;
import ink.ziip.championshipscore.platform.bukkit.minehunt.MineHuntScatter;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;

class MineHuntEventsTest {
    @ParameterizedTest
    @ValueSource(
            strings = {
                "/seed",
                "/mineCraft:SEED",
                "/locate structure",
                "/minecraft:locate biome",
                "/execute as @s run locate structure stronghold",
                "/minecraft:execute run minecraft:execute run minecraft:seed"
            })
    void blocksWorldDiscovery(String command) {
        assertTrue(MineHuntEvents.blocked(command));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/cc play leave",
                "/tell Bob locate this",
                "/seeds",
                "/minecraft:execute run say hello"
            })
    void allowsOtherCommands(String command) {
        assertFalse(MineHuntEvents.blocked(command));
    }

    @Test
    void onlySpecificHazardsAreScaled() {
        var defaults = MineHuntSettings.defaults();
        assertEquals(.3, MineHuntEvents.damageFactor(defaults, true, false));
        assertEquals(.7, MineHuntEvents.damageFactor(defaults, false, true));
        assertEquals(1, MineHuntEvents.damageFactor(defaults, false, false));
    }

    @Test
    void ringSamplesStayWithinMapAndConfiguredJitter() {
        var rng = new Random(2);
        var s = MineHuntSettings.defaults();
        for (int i = 0; i < 500; i++) {
            var p = MineHuntScatter.ring(rng, s, 3000, i % 5, 5, i % 36);
            assertEquals(s.runnerRingRadius(), Math.hypot(p.x(), p.z()), s.runnerRingJitter() + 1);
            var other = MineHuntScatter.ring(rng, s, 40, i % 5, 5, 0);
            assertTrue(Math.abs(other.x()) <= 40 && Math.abs(other.z()) <= 40);
        }
    }

    @Test
    void recognizesPlainAndDyedBundles() {
        assertFalse(MineHuntEvents.isBundle(null));
        var item = mock(ItemStack.class);
        when(item.getType()).thenReturn(Material.BUNDLE, Material.BLUE_BUNDLE, Material.COMPASS);
        assertTrue(MineHuntEvents.isBundle(item));
        assertTrue(MineHuntEvents.isBundle(item));
        assertFalse(MineHuntEvents.isBundle(item));
    }

    @Test
    void restrictedPlayerCannotClickDragOrDropBeforeSpectatorConversion() {
        var match = mock(MineHuntMatch.class, RETURNS_DEEP_STUBS);
        var events = new MineHuntEvents(match, null);
        var player = mock(Player.class);
        when(match.current()).thenReturn(true);
        when(match.worlds().contains(player.getWorld())).thenReturn(true);
        when(match.audience(player.getUniqueId())).thenReturn(true);
        when(match.restricted(player)).thenReturn(true);
        var click = mock(InventoryClickEvent.class);
        var drag = mock(InventoryDragEvent.class);
        var drop = mock(PlayerDropItemEvent.class);
        when(click.getWhoClicked()).thenReturn(player);
        when(drag.getWhoClicked()).thenReturn(player);
        when(drop.getPlayer()).thenReturn(player);

        events.click(click);
        events.drag(drag);
        events.drop(drop);

        verify(click).setCancelled(true);
        verify(drag).setCancelled(true);
        verify(drop).setCancelled(true);
    }

    @Test
    void compassCanMoveBetweenStorageHotbarAndOffhandOnly() {
        boolean self = true;
        for (int raw = -1; raw <= 46; raw++) {
            boolean storage = raw >= 9 && raw <= 45;
            assertEquals(storage, MineHuntEvents.personalSlot(self, 5, raw));
            for (var action :
                    List.of(
                            InventoryAction.PICKUP_ALL,
                            InventoryAction.PLACE_ONE,
                            InventoryAction.HOTBAR_SWAP,
                            InventoryAction.SWAP_WITH_CURSOR,
                            InventoryAction.MOVE_TO_OTHER_INVENTORY))
                assertEquals(storage, MineHuntEvents.allowedMove(self, 5, raw, action));
        }
        assertFalse(MineHuntEvents.allowedMove(self, 5, 9, InventoryAction.DROP_ONE_SLOT));
    }

    @Test
    void externalViewsBlockShiftTransfersTopSwapsAndMixedDrags() {
        for (int size : List.of(3, 5, 9, 27, 54)) {
            for (var action : InventoryAction.values())
                assertFalse(MineHuntEvents.allowedMove(false, size, size - 1, action));
            assertFalse(
                    MineHuntEvents.allowedMove(
                            false, size, size, InventoryAction.MOVE_TO_OTHER_INVENTORY));
            assertTrue(MineHuntEvents.allowedMove(false, size, size, InventoryAction.HOTBAR_SWAP));
            assertFalse(
                    Set.of(size - 1, size).stream()
                            .allMatch(raw -> MineHuntEvents.personalSlot(false, size, raw)));
        }
    }
}
