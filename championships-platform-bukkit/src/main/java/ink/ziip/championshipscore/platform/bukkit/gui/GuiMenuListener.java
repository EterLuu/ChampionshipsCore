package ink.ziip.championshipscore.platform.bukkit.gui;

import org.bukkit.event.*;
import org.bukkit.event.inventory.*;

import java.util.logging.*;

public final class GuiMenuListener implements Listener {
    private final Logger logger;

    public GuiMenuListener(Logger logger) {
        this.logger = logger;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void click(InventoryClickEvent event) {
        var top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof MenuLayoutView view)) return;
        event.setCancelled(true);
        try {
            view.guiMenu().dispatch(top, event);
        } catch (RuntimeException failure) {
            logger.log(Level.WARNING, "Menu action failed at slot " + event.getRawSlot(), failure);
        } finally {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof MenuLayoutView)
            event.setCancelled(true);
    }

    @EventHandler
    public void close(InventoryCloseEvent event) {
        var top = event.getView().getTopInventory();
        if (top.getHolder() instanceof MenuLayoutView view) view.guiMenu().close(top);
    }
}
