package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.message.ConfiguredGui;
import ink.ziip.championshipscore.core.gui.MenuId;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

/** Seed the creative inventory once. Builders may move, drop or replace both tools. */
public final class StudioWorkbench {
    static final String COMPASS = "studio-hub";

    private StudioWorkbench() {}

    static ItemStack tool(String action, Material material) {
        var item =
                ConfiguredGui.item(
                        MenuId.MAP_EDITOR_PREPARE_TOOLBAR.path() + ".items." + action,
                        null,
                        Map.of(),
                        new ItemStack(material));
        PrepareKeys.setAction(item, action);
        return item;
    }

    static void apply(Player player) {
        var inventory = player.getInventory();
        inventory.clear();
        inventory.setArmorContents(new ItemStack[4]);
        inventory.setItemInOffHand(null);
        player.setItemOnCursor(null);
        inventory.setItem(0, new ItemStack(Material.WOODEN_AXE));
        inventory.setItem(8, tool(COMPASS, Material.COMPASS));
    }

    static void replenish(Player player, PrepareSession session) {
        var inv = player.getInventory();
        boolean compass = false, axe = false;
        for (var item : inv.getContents()) {
            if (item == null) continue;
            compass |= COMPASS.equals(PrepareKeys.actionOf(item));
            axe |= item.getType() == Material.WOODEN_AXE;
        }
        int slot = inv.firstEmpty();
        if (!compass && slot >= 0) inv.setItem(slot, tool(COMPASS, Material.COMPASS));
        slot = inv.firstEmpty();
        if (session.sandbox() && !axe && slot >= 0)
            inv.setItem(slot, new ItemStack(Material.WOODEN_AXE));
    }
}
