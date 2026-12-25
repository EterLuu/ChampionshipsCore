package ink.ziip.championshipscore.games.craftingfeast.runtime;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.*;

import java.util.List;

/**
 * Team-local storage for a shared kitchen. Native crafting and stonecutting already use per-viewer
 * inventories. Virtual furnaces need an explicit cooking clock.
 */
final class FeastStation implements InventoryHolder {
    private final Inventory inventory;
    private final Material type;
    private ItemStack previous;
    private CookingRecipe<?> recipe;
    private int ticks;

    static boolean storesItems(Material type) {
        return type != Material.CRAFTING_TABLE && type != Material.STONECUTTER;
    }

    FeastStation(Material type) {
        this.type = type;
        inventory = Bukkit.createInventory(this, InventoryType.valueOf(type.name()));
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    void close() {
        for (var viewer : List.copyOf(inventory.getViewers())) viewer.closeInventory();
        inventory.clear();
    }

    /** Like the physical kitchens, supply coal and advance once per second. */
    void tick() {
        if (type == Material.BARREL || type == Material.CHEST) return;
        if (inventory.getItem(1) == null) inventory.setItem(1, new ItemStack(Material.COAL));
        var input = inventory.getItem(0);
        if (input == null || input.getType().isAir()) {
            previous = null;
            ticks = 0;
            return;
        }
        if (!input.isSimilar(previous)) {
            previous = input.clone();
            recipe = recipe(input);
            ticks = 0;
        }
        if (recipe == null) return;
        var result = recipe.getResult();
        var output = inventory.getItem(2);
        if (output != null) {
            if (!output.isSimilar(result)
                    || output.getAmount() + result.getAmount() > output.getMaxStackSize()) return;
            result.setAmount(result.getAmount() + output.getAmount());
        }
        ticks += 20;
        if (ticks < recipe.getCookingTime()) return;
        ticks = 0;
        inventory.setItem(
                0, input.getAmount() == 1 ? null : input.asQuantity(input.getAmount() - 1));
        inventory.setItem(2, result);
    }

    private CookingRecipe<?> recipe(ItemStack input) {
        var recipes = Bukkit.recipeIterator();
        while (recipes.hasNext()) {
            if (!(recipes.next() instanceof CookingRecipe<?> cooking)) continue;
            boolean matches =
                    switch (type) {
                        case FURNACE -> cooking instanceof FurnaceRecipe;
                        case SMOKER -> cooking instanceof SmokingRecipe;
                        case BLAST_FURNACE -> cooking instanceof BlastingRecipe;
                        default -> false;
                    };
            if (matches && cooking.getInputChoice().test(input)) return cooking;
        }
        return null;
    }
}
