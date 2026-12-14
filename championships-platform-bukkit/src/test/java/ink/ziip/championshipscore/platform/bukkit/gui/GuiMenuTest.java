package ink.ziip.championshipscore.platform.bukkit.gui;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

class GuiMenuTest {
    @Test
    void readOnlyWindowRejectsStaleAndForeignClicksAndIsolatesFailures() {
        var calls = new AtomicInteger();
        var player = mock(Player.class);
        var window = mock(InventoryView.class);
        var top = mock(Inventory.class);
        var holder = mock(MenuLayoutView.class);
        var click = mock(InventoryClickEvent.class);
        var drag = mock(InventoryDragEvent.class);
        var close = mock(InventoryCloseEvent.class);
        var listener = new GuiMenuListener(mock(Logger.class));
        var menu =
                GuiMenu.builder("Menu", 1)
                        .onClick(
                                1,
                                e -> {
                                    throw new IllegalStateException();
                                })
                        .onClick(2, e -> calls.incrementAndGet())
                        .build();
        when(window.getTopInventory()).thenReturn(top);
        when(player.isOnline()).thenReturn(true);
        when(player.getOpenInventory()).thenReturn(window);
        when(top.getHolder()).thenReturn(holder);
        when(holder.guiMenu()).thenReturn(menu);
        when(click.getView()).thenReturn(window);
        when(drag.getView()).thenReturn(window);
        when(close.getView()).thenReturn(window);
        when(click.getWhoClicked()).thenReturn(player);
        when(click.getClickedInventory()).thenReturn(top);
        when(click.getRawSlot()).thenReturn(1, 2);
        menu.bind(player, top);
        listener.drag(drag);
        verify(drag).setCancelled(true);
        listener.click(click);
        listener.click(click);
        verify(click, atLeastOnce()).setCancelled(true);
        assertEquals(1, calls.get());
        when(click.getClickedInventory()).thenReturn(null);
        listener.click(click);
        when(click.getClickedInventory()).thenReturn(top);
        menu.bind(mock(Player.class), top);
        listener.click(click);
        menu.bind(player, top);
        listener.close(close);
        listener.click(click);
        menu.bind(player, mock(Inventory.class));
        listener.click(click);
        assertEquals(1, calls.get());
        assertThrows(
                IndexOutOfBoundsException.class, () -> GuiMenu.builder("x", 1).onClick(9, e -> {}));
    }
}
