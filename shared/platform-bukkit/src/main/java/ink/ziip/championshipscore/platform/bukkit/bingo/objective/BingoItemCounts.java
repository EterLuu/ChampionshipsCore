package ink.ziip.championshipscore.platform.bukkit.bingo.objective;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** One entity-thread observation shared by all item cells, including armour and the offhand. */
public final class BingoItemCounts {
    private record Potion(Material form, String effect) {}

    private final Map<Material, Integer> counts = new HashMap<>();
    private final Map<Potion, Integer> potions = new HashMap<>();

    public BingoItemCounts(Player player) {
        for (ItemStack stack : player.getInventory().getContents()) {
            if (stack == null) continue;
            int amount = stack.getAmount();
            if (amount <= 0) continue;
            Material material = stack.getType();
            counts.merge(material, amount, Integer::sum);
            if ((material == Material.POTION
                            || material == Material.SPLASH_POTION
                            || material == Material.LINGERING_POTION)
                    && stack.getItemMeta() instanceof PotionMeta meta) {
                var type = meta.getBasePotionType();
                if (type == null) continue;
                var effect = type.name().toLowerCase(Locale.ROOT);
                if (effect.startsWith("strong_") || effect.startsWith("long_"))
                    effect = effect.substring(effect.indexOf('_') + 1);
                potions.merge(new Potion(material, effect), amount, Integer::sum);
            }
        }
    }

    int amount(Material material, String effect) {
        return effect == null
                ? counts.getOrDefault(material, 0)
                : potions.getOrDefault(new Potion(material, effect), 0);
    }

    public boolean has(Material material, int count) {
        return counts.getOrDefault(material, 0) >= count;
    }

    public boolean hasPotion(Material material, String effect, int count) {
        return potions.getOrDefault(new Potion(material, effect), 0) >= count;
    }

    public boolean hasAny(Set<Material> members, int count) {
        for (var material : members) if (has(material, count)) return true;
        return false;
    }

    public boolean hasAll(Set<Material> members, int count) {
        for (var material : members) if (!has(material, count)) return false;
        return !members.isEmpty();
    }
}
