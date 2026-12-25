package ink.ziip.championshipscore.games.buildmart.runtime;

import ink.ziip.championshipscore.core.util.Enchants;
import ink.ziip.championshipscore.games.buildmart.mechanics.BuildMartArenaMap;

import io.papermc.paper.registry.keys.EnchantmentKeys;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

final class BuildMartKit {
    private BuildMartKit() {}

    static void repair(Player player, BuildMartArenaMap map) {
        restore(player, unbreakable(new ItemStack(Material.ELYTRA)), 38);
        if (map != null) {
            restore(player, map.item(), 40);
            map.push(player);
        }
        int slot = 0;
        for (var tool :
                List.of(
                        efficientFortunePickaxe(),
                        silkTouchPickaxe(),
                        efficientUnbreakable(new ItemStack(Material.DIAMOND_SHOVEL)),
                        efficientUnbreakable(new ItemStack(Material.DIAMOND_AXE)),
                        efficientShears())) restore(player, tool, slot++);
    }

    static void restore(Player player, ItemStack item, int preferred) {
        var inventory = player.getInventory();
        for (var existing : inventory.getContents())
            if (existing != null && item.isSimilar(existing)) return;
        var current = inventory.getItem(preferred);
        if (current == null || current.isEmpty()) inventory.setItem(preferred, item);
        else
            for (var overflow : inventory.addItem(item).values())
                player.getWorld().dropItem(player.getLocation(), overflow);
    }

    private static ItemStack efficientFortunePickaxe() {
        ItemStack item = new ItemStack(Material.DIAMOND_PICKAXE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.EFFICIENCY), 3, true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.FORTUNE), 3, true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static ItemStack silkTouchPickaxe() {
        ItemStack item = new ItemStack(Material.DIAMOND_PICKAXE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.EFFICIENCY), 3, true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.SILK_TOUCH), 1, true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static ItemStack efficientUnbreakable(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.EFFICIENCY), 3, true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.SILK_TOUCH), 1, true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static ItemStack unbreakable(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static ItemStack efficientShears() {
        ItemStack item = unbreakable(new ItemStack(Material.SHEARS));
        item.addUnsafeEnchantment(Enchants.get(EnchantmentKeys.EFFICIENCY), 3);
        return item;
    }
}
