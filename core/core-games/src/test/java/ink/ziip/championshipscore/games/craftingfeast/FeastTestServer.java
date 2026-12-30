package ink.ziip.championshipscore.games.craftingfeast;

import static ink.ziip.championshipscore.support.TestObjects.*;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.BlockType;
import org.bukkit.inventory.*;

import java.lang.reflect.Field;
import java.util.*;
import java.util.function.Supplier;

public final class FeastTestServer implements AutoCloseable {
    private final Field server = field(Bukkit.class, "server");
    private final Server previous = Bukkit.getServer();
    private final Field blockType = field(Material.class, "blockType");
    private final Field itemType = field(Material.class, "itemType");
    private final Map<Material, Object> blocks = new EnumMap<>(Material.class);
    private final Map<Material, Object> items = new EnumMap<>(Material.class);

    public FeastTestServer(Recipe... recipes) throws ReflectiveOperationException {
        server.set(
                null,
                proxy(
                        Server.class,
                        (p, method, args) -> {
                            if (method.getName().equals("recipeIterator"))
                                return List.of(recipes).iterator();
                            throw new AssertionError(
                                    "Unexpected server access: " + method.getName());
                        }));
    }

    public void block(Material material) throws IllegalAccessException {
        blocks.putIfAbsent(material, blockType.get(material));
        blockType.set(
                material, (Supplier<BlockType>) () -> proxy(BlockType.class, (p, m, a) -> false));
    }

    public void nonBlock(Material material) throws IllegalAccessException {
        blocks.putIfAbsent(material, blockType.get(material));
        blockType.set(material, (Supplier<BlockType>) () -> null);
    }

    public void item(Material material) throws IllegalAccessException {
        items.putIfAbsent(material, itemType.get(material));
        itemType.set(material, (Supplier<ItemType>) () -> proxy(ItemType.class, (p, m, a) -> 64));
    }

    @Override
    public void close() throws IllegalAccessException {
        server.set(null, previous);
        for (var entry : blocks.entrySet()) blockType.set(entry.getKey(), entry.getValue());
        for (var entry : items.entrySet()) itemType.set(entry.getKey(), entry.getValue());
    }

    // Paper validates recipe inputs against the server registry in its constructors.
    public static Recipe recipe(Class<? extends Recipe> type, Material input, Material output)
            throws ReflectiveOperationException {
        var choice = allocate(RecipeChoice.MaterialChoice.class);
        set(choice, "choices", List.of(input));
        var recipe = allocate(type);
        set(recipe, "key", NamespacedKey.minecraft(output.name().toLowerCase(Locale.ROOT)));
        set(recipe, "output", stack(output));
        if (recipe instanceof ShapedRecipe) set(recipe, "ingredients", Map.of('X', choice));
        else set(recipe, "ingredient", choice);
        return recipe;
    }

    private static ItemStack stack(Material type) {
        return new ItemStack() {
            @Override
            public Material getType() {
                return type;
            }

            @Override
            public ItemStack clone() {
                return this;
            }
        };
    }
}
