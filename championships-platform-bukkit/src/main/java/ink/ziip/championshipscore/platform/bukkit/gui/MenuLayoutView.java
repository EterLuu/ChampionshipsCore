package ink.ziip.championshipscore.platform.bukkit.gui;

import org.bukkit.inventory.InventoryHolder;

/** Adapter for live menus whose holders also keep paging and refresh state. */
public interface MenuLayoutView extends InventoryHolder {
    GuiMenu guiMenu();
}
