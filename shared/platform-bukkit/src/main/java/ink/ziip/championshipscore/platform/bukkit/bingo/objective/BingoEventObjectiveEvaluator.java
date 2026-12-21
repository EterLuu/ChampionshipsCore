package ink.ziip.championshipscore.platform.bukkit.bingo.objective;

import ink.ziip.championshipscore.platform.bukkit.bingo.presentation.BingoMilestones;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Authoritative Bukkit evaluation of every pollable Bingo event objective. */
public final class BingoEventObjectiveEvaluator {
    private static final Map<String, List<Material>> WEAR_FAMILIES =
            Map.of(
                    "LEATHER",
                            List.of(
                                    Material.LEATHER_HELMET,
                                    Material.LEATHER_CHESTPLATE,
                                    Material.LEATHER_LEGGINGS,
                                    Material.LEATHER_BOOTS),
                    "IRON",
                            List.of(
                                    Material.IRON_HELMET,
                                    Material.IRON_CHESTPLATE,
                                    Material.IRON_LEGGINGS,
                                    Material.IRON_BOOTS),
                    "GOLDEN",
                            List.of(
                                    Material.GOLDEN_HELMET,
                                    Material.GOLDEN_CHESTPLATE,
                                    Material.GOLDEN_LEGGINGS,
                                    Material.GOLDEN_BOOTS),
                    "DIAMOND",
                            List.of(
                                    Material.DIAMOND_HELMET,
                                    Material.DIAMOND_CHESTPLATE,
                                    Material.DIAMOND_LEGGINGS,
                                    Material.DIAMOND_BOOTS),
                    "COPPER",
                            List.of(
                                    Material.COPPER_HELMET,
                                    Material.COPPER_CHESTPLATE,
                                    Material.COPPER_LEGGINGS,
                                    Material.COPPER_BOOTS),
                    "CHAIN",
                            List.of(
                                    Material.CHAINMAIL_HELMET,
                                    Material.CHAINMAIL_CHESTPLATE,
                                    Material.CHAINMAIL_LEGGINGS,
                                    Material.CHAINMAIL_BOOTS));

    private BingoEventObjectiveEvaluator() {}

    public static boolean matches(
            Player player,
            BingoEventObjectiveRule rule,
            BingoObjectiveProgressTracker progress,
            BingoMilestones.Observer observer,
            int cell) {
        UUID playerId = player.getUniqueId();
        var trigger = rule.trigger();
        String param = rule.param();
        int count = rule.count();
        return switch (trigger) {
            case WEAR ->
                    "CHAIN".equalsIgnoreCase(param)
                            ? wearsAny(player, param)
                            : wearsFull(player, param);
            case WEAR_FULL_ENCHANTED -> wearsFullEnchanted(player);
            case WEAR_DYED ->
                    count >= 4
                            ? wearsFullDyedLeatherDistinct(player)
                            : observer.measure(
                                    cell, distinctDyedLeatherColors(player), count, true);
            case WEAR_DURATION -> wearDurationMet(player, playerId, param, count, progress);
            case EFFECT -> hasEffect(player, param);
            case EFFECT_AT_ONCE ->
                    observer.measure(cell, player.getActivePotionEffects().size(), count, true);
            case REACH_LEVEL ->
                    observer.measure(
                            cell, player.getLevel(), parseIntOr(param, Integer.MAX_VALUE), false);
            case REACH -> atReach(player, param);
            case HUNGER_EMPTY -> player.getFoodLevel() == 0;
            case SPY -> spyOn(player, param);
            case UNIQUE_COLLECT ->
                    observer.measure(
                            cell, distinctMembersHeld(player, rule.members()), count, true);
            case ALL_COLLECT ->
                    !rule.members().isEmpty()
                            && observer.measure(
                                    cell,
                                    storageMembers(player, rule.members()),
                                    rule.members().size(),
                                    true);
            case STACK_OF_64 -> observer.measure(cell, largestStack(player), 64, false);
            case FILL_INVENTORY_UNIQUE -> fillInventoryUniqueMet(player);
            case CRAFT_UNIQUE ->
                    observer.measure(
                            cell, progress.distinctCount(playerId, "craft_unique"), count, true);
            case EAT_UNIQUE ->
                    observer.measure(
                            cell, progress.distinctCount(playerId, "eat_unique"), count, true);
            case EAT_ALL ->
                    observer.measure(cell, progress.eaten(playerId, rule.members()), count, true);
            case BREED_UNIQUE ->
                    observer.measure(
                            cell, progress.distinctCount(playerId, "breed_unique"), count, true);
            case LEASH_UNIQUE ->
                    observer.measure(cell, distinctLeashedSpecies(player), count, true);
            case COMPOST_UNIQUE ->
                    observer.measure(
                            cell, progress.distinctCount(playerId, "compost_unique"), count, true);
            case KILL_FAMILY ->
                    observer.measure(
                            cell,
                            progress.count(
                                    playerId, "kill_family:" + param.toUpperCase(Locale.ROOT)),
                            count,
                            false);
            case KILL_UNIQUE ->
                    observer.measure(
                            cell,
                            progress.distinctCount(
                                    playerId, "kill_unique:" + param.toUpperCase(Locale.ROOT)),
                            count,
                            true);
            case VISIT_BIOMES ->
                    observer.measure(
                            cell,
                            visitBiomes(player, playerId, param, rule.biomeKeys(), progress),
                            count,
                            true);
            case ADVANCEMENT_COUNT ->
                    observer.measure(
                            cell, progress.count(playerId, "advancement_count"), count, false);
            case SPY_UNIQUE ->
                    observer.measure(cell, spyUnique(player, playerId, progress), count, true);
            default -> false;
        };
    }

    private static boolean wearDurationMet(
            Player player,
            UUID playerId,
            String param,
            int minutes,
            BingoObjectiveProgressTracker progress) {
        ItemStack helmet = player.getInventory().getHelmet();
        boolean active =
                "CARVED_PUMPKIN".equalsIgnoreCase(param)
                        && helmet != null
                        && helmet.getType() == Material.CARVED_PUMPKIN;
        return progress.observeElapsed(playerId, "wear_duration:" + param, active)
                >= minutes * 60_000L;
    }

    private static boolean wearsAny(Player player, String family) {
        List<Material> pieces = WEAR_FAMILIES.get(family.toUpperCase(Locale.ROOT));
        if (pieces == null) return false;
        for (ItemStack item : player.getInventory().getArmorContents()) {
            if (item != null && pieces.contains(item.getType())) return true;
        }
        return false;
    }

    private static boolean wearsFull(Player player, String family) {
        List<Material> pieces = WEAR_FAMILIES.get(family.toUpperCase(Locale.ROOT));
        if (pieces == null) return false;
        Set<Material> needed = EnumSet.copyOf(pieces);
        for (ItemStack item : player.getInventory().getArmorContents()) {
            if (item == null || !needed.remove(item.getType())) return false;
        }
        return needed.isEmpty();
    }

    private static boolean wearsFullEnchanted(Player player) {
        for (ItemStack item : player.getInventory().getArmorContents()) {
            if (item == null) return false;
            ItemMeta meta = item.getItemMeta();
            if (meta == null || !meta.hasEnchants()) return false;
        }
        return true;
    }

    private static int distinctDyedLeatherColors(Player player) {
        Set<Integer> colors = new HashSet<>();
        for (ItemStack item : player.getInventory().getArmorContents()) {
            if (item != null
                    && item.getItemMeta() instanceof LeatherArmorMeta meta
                    && meta.isDyed()) {
                colors.add(meta.getColor().asRGB());
            }
        }
        return colors.size();
    }

    private static boolean wearsFullDyedLeatherDistinct(Player player) {
        Set<Integer> colors = new HashSet<>();
        for (ItemStack item : player.getInventory().getArmorContents()) {
            if (item == null
                    || !(item.getItemMeta() instanceof LeatherArmorMeta meta)
                    || !meta.isDyed()
                    || !colors.add(meta.getColor().asRGB())) return false;
        }
        return colors.size() == 4;
    }

    private static boolean hasEffect(Player player, String effect) {
        String normalized = effect.toLowerCase(Locale.ROOT);
        NamespacedKey key =
                normalized.indexOf(':') >= 0
                        ? NamespacedKey.fromString(normalized)
                        : NamespacedKey.minecraft(normalized);
        PotionEffectType type = key == null ? null : Registry.MOB_EFFECT.get(key);
        return type != null && player.hasPotionEffect(type);
    }

    private static boolean atReach(Player player, String place) {
        World world = player.getWorld();
        Location location = player.getLocation();
        return switch (place.toUpperCase(Locale.ROOT)) {
            case "BEDROCK" ->
                    location.getY() < world.getMinHeight() + 10.0
                            && location.clone().add(0, -1, 0).getBlock().getType()
                                    == Material.BEDROCK;
            case "HEIGHT_LIMIT" -> location.getY() >= world.getMaxHeight();
            case "NETHER_ROOF" ->
                    world.getEnvironment() == World.Environment.NETHER && location.getY() >= 128.0;
            default -> false;
        };
    }

    private static boolean fillInventoryUniqueMet(Player player) {
        Set<Material> distinct = EnumSet.noneOf(Material.class);
        ItemStack[] contents = player.getInventory().getStorageContents();
        if (contents.length == 0) return false;
        for (ItemStack item : contents) {
            if (item == null || item.getType().isAir() || !distinct.add(item.getType()))
                return false;
        }
        return true;
    }

    private static int distinctLeashedSpecies(Player player) {
        Set<EntityType> species = EnumSet.noneOf(EntityType.class);
        for (Entity entity :
                player.getWorld().getNearbyEntities(player.getLocation(), 12, 12, 12)) {
            if (entity instanceof LivingEntity living
                    && living.isLeashed()
                    && living.getLeashHolder() == player) {
                species.add(entity.getType());
            }
        }
        return species.size();
    }

    private static int visitBiomes(
            Player player,
            UUID playerId,
            String param,
            Set<String> biomeKeys,
            BingoObjectiveProgressTracker progress) {
        var key = player.getLocation().getBlock().getBiome().getKey();
        String shortKey = key.getKey();
        String fullKey = key.asString();
        if (biomeKeys.contains(shortKey) || biomeKeys.contains(fullKey)) {
            progress.recordDistinct(playerId, "visit_biomes:" + param, fullKey);
        }
        return progress.distinctCount(playerId, "visit_biomes:" + param);
    }

    private static int distinctMembersHeld(Player player, Set<Material> members) {
        Set<Material> distinct = EnumSet.noneOf(Material.class);
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && members.contains(item.getType())) distinct.add(item.getType());
        }
        return distinct.size();
    }

    /** Returns whether the player's storage contains every requested material at least once. */
    public static boolean hasAllMembers(Player player, Set<Material> members) {
        return !members.isEmpty() && storageMembers(player, members) == members.size();
    }

    private static int storageMembers(Player player, Set<Material> members) {
        Set<Material> held = EnumSet.noneOf(Material.class);
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item != null && !item.getType().isAir()) held.add(item.getType());
        }
        held.retainAll(members);
        return held.size();
    }

    private static int largestStack(Player player) {
        int best = 0;
        for (ItemStack item : player.getInventory().getStorageContents())
            if (item != null) best = Math.max(best, item.getAmount());
        return best;
    }

    private static boolean spyOn(Player player, String entityType) {
        if (!usingSpyglass(player)) return false;
        RayTraceResult result =
                player.getWorld()
                        .rayTraceEntities(
                                player.getEyeLocation(),
                                player.getEyeLocation().getDirection(),
                                64,
                                entity ->
                                        entity instanceof Mob
                                                && entity.getType()
                                                        .name()
                                                        .equalsIgnoreCase(entityType)
                                                && player.hasLineOfSight(entity));
        return result != null && result.getHitEntity() != null;
    }

    private static int spyUnique(
            Player player, UUID playerId, BingoObjectiveProgressTracker progress) {
        if (!usingSpyglass(player)) return 0;
        RayTraceResult result =
                player.getWorld()
                        .rayTraceEntities(
                                player.getEyeLocation(),
                                player.getEyeLocation().getDirection(),
                                64,
                                entity ->
                                        entity instanceof Mob
                                                && entity != player
                                                && player.hasLineOfSight(entity));
        if (result == null || result.getHitEntity() == null) return 0;
        progress.recordDistinct(playerId, "spy_unique", result.getHitEntity().getType().name());
        return progress.distinctCount(playerId, "spy_unique");
    }

    private static boolean usingSpyglass(Player player) {
        return player.isHandRaised()
                && (player.getInventory().getItemInMainHand().getType() == Material.SPYGLASS
                        || player.getInventory().getItemInOffHand().getType() == Material.SPYGLASS);
    }

    private static int parseIntOr(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
