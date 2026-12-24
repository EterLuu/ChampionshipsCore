package ink.ziip.championshipscore.games.riptiderush.mechanics;

import ink.ziip.championshipscore.core.config.message.RiptideRushMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/** Temporary answer items never replace armour, and the original inventory is restored on exit. */
public record RiptideColorFloorInventory(ItemStack[] storage, ItemStack offHand) {
    public static RiptideColorFloorInventory capture(PlayerInventory inventory) {
        ItemStack[] storage = inventory.getStorageContents().clone();
        for (int i = 0; i < storage.length; i++) storage[i] = copy(storage[i]);
        return new RiptideColorFloorInventory(storage, copy(inventory.getItemInOffHand()));
    }

    public static Component indicator(RiptideColorFloorRun run) {
        return LegacyText.component(RiptideRushMessages.RIPTIDE_RUSH_FLOOR_INDICATOR)
                .replaceText(b -> b.matchLiteral("%block%").replacement(block(run)));
    }

    public static Component block(RiptideColorFloorRun run) {
        return Component.translatable(
                "block.minecraft." + run.target().name().toLowerCase(java.util.Locale.ROOT),
                NamedTextColor.AQUA);
    }

    public static void show(PlayerInventory inventory, RiptideColorFloorRun run) {
        var name = indicator(run);
        var item = new ItemStack(run.target(), 64);
        item.editMeta(meta -> meta.displayName(name.decoration(TextDecoration.ITALIC, false)));
        show(inventory, item);
    }

    static void show(PlayerInventory inventory, ItemStack target) {
        ItemStack[] items = new ItemStack[inventory.getStorageContents().length];
        for (int i = 0; i < items.length; i++) items[i] = target.clone();
        inventory.setStorageContents(items);
        inventory.setItemInOffHand(target.clone());
    }

    public void restore(PlayerInventory inventory) {
        inventory.setStorageContents(storage);
        inventory.setItemInOffHand(offHand);
    }

    private static ItemStack copy(ItemStack item) {
        return item == null ? null : item.clone();
    }
}
