package ink.ziip.championshipscore.games.craftingfeast.model;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.Set;

/**
 * A customer's vanilla item request, not a crafting recipe. The optional villager profession and
 * biome keys mark the order's category and main process on the customer; {@link #tier()} marks its
 * value through the villager badge level.
 */
public record FeastRequest(
        String id,
        String name,
        Set<Material> answers,
        boolean clue,
        int amount,
        int points,
        String profession,
        String biome) {
    public FeastRequest {
        answers = Set.copyOf(answers);
        if (id == null
                || id.isBlank()
                || name == null
                || name.isBlank()
                || answers.isEmpty()
                || (!clue && answers.size() != 1)
                || (clue && amount != 1)
                || answers.contains(Material.AIR)
                || answers.contains(Material.CAVE_AIR)
                || answers.contains(Material.VOID_AIR)
                || amount < 1
                || amount > 64
                || points < 1
                || points > 10000
                || (profession != null && profession.isBlank())
                || (biome != null && biome.isBlank()))
            throw new IllegalArgumentException("Invalid Crafting Feast request: " + id);
    }

    public FeastRequest(
            String id,
            String name,
            Material material,
            int amount,
            int points,
            String profession,
            String biome) {
        this(
                id,
                name,
                material == null ? Set.of() : Set.of(material),
                false,
                amount,
                points,
                profession,
                biome);
    }

    /** The named item of an exact order; clue orders have no designated answer. */
    public Material material() {
        return clue ? null : answers.iterator().next();
    }

    public FeastRequest(String id, String name, Material material, int amount, int points) {
        this(id, name, material, amount, points, null, null);
    }

    /** Badge level 1..5 (stone, iron, gold, emerald, diamond) from the order's base points. */
    public int tier() {
        if (points <= 100) return 1;
        if (points <= 130) return 2;
        if (points <= 160) return 3;
        if (points <= 190) return 4;
        return 5;
    }

    public static final Set<Material> KITCHEN_TOOLS =
            Set.of(Material.NETHERITE_PICKAXE, Material.NETHERITE_AXE, Material.NETHERITE_SHOVEL);

    public static final NamespacedKey ISSUED_TOOL_KEY =
            new NamespacedKey("championshipscore", "craftingfeast_issued_tool");

    /** True for unbreakable/PDC-marked harvest tools issued by the kitchen at match start. */
    public static boolean isIssuedTool(ItemStack stack) {
        if (stack == null || !KITCHEN_TOOLS.contains(stack.getType())) return false;
        try {
            if (!stack.hasItemMeta()) return false;
            var meta = stack.getItemMeta();
            if (meta == null) return true;
            return meta.isUnbreakable()
                    || meta.getPersistentDataContainer()
                            .has(ISSUED_TOOL_KEY, PersistentDataType.BYTE);
        } catch (RuntimeException ignored) {
            // Headless unit tests without a Bukkit ItemFactory still flag meta-bearing tools.
            return true;
        }
    }

    public boolean matchesItem(ItemStack stack) {
        return stack != null
                && !isIssuedTool(stack)
                && answers.contains(stack.getType())
                && (clue || !stack.hasItemMeta());
    }

    public boolean accepts(ItemStack stack) {
        return matchesItem(stack) && stack.getAmount() >= amount;
    }

    /**
     * Total matching item count across {@code contents}, or {@code -1} if any non-empty slot holds
     * an unaccepted item.
     */
    public int countMatching(Iterable<ItemStack> contents) {
        int total = 0;
        for (ItemStack stack : contents) {
            if (stack == null || stack.getType() == Material.AIR || stack.getAmount() < 1) continue;
            if (!matchesItem(stack)) return -1;
            total += stack.getAmount();
        }
        return total;
    }

    /** A shelf can hold split stacks, but every deposited item must match the order. */
    public boolean fills(Iterable<ItemStack> contents) {
        return countMatching(contents) >= amount;
    }

    /** Delivery orders pay their base points plus the map's delivery bonus, without tips. */
    public int deliveryPoints(int bonusPercent) {
        return points * (100 + bonusPercent) / 100;
    }
}
