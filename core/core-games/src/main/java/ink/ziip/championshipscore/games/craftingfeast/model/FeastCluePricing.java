package ink.ziip.championshipscore.games.craftingfeast.model;

import org.bukkit.Material;

import java.util.*;

/**
 * Normalizes legacy flat-100 clue prices against the map's own exact-dish pricing and raw supplies
 * so riddles pay for their real production effort plus a riddle-solving bonus, and strips issued
 * uncraftable Netherite harvest tools when craftable tool tiers exist in the same answer set.
 */
public final class FeastCluePricing {
    public static final int LEGACY_FLAT_CLUE_POINTS = 100;
    public static final int RIDDLE_BONUS_POINTS = 20;
    public static final int RAW_MATERIAL_BASE_POINTS = 70;

    private static final List<String> FAMILY_SUFFIXES =
            List.of(
                    "_STAINED_GLASS_PANE",
                    "_GLAZED_TERRACOTTA",
                    "_CONCRETE_POWDER",
                    "_STAINED_GLASS",
                    "_CHEST_BOAT",
                    "_TERRACOTTA",
                    "_FENCE_GATE",
                    "_TRAPDOOR",
                    "_HARNESS",
                    "_CUSHION",
                    "_BANNER",
                    "_CARPET",
                    "_CANDLE",
                    "_BUNDLE",
                    "_STAIRS",
                    "_FENCE",
                    "_SIGN",
                    "_BOAT",
                    "_DOOR",
                    "_SLAB",
                    "_WALL",
                    "_WOOL",
                    "_BED",
                    "_DYE");

    private FeastCluePricing() {}

    public static List<FeastRequest> calibrateMenu(
            List<FeastRequest> rawMenu,
            List<FeastRequest> extraRequests,
            Set<Material> rawAvailableMaterials) {
        return calibrateMenu(rawMenu, extraRequests, rawAvailableMaterials, Set.of());
    }

    public static List<FeastRequest> calibrateMenu(
            List<FeastRequest> rawMenu,
            List<FeastRequest> extraRequests,
            Set<Material> rawAvailableMaterials,
            Set<Material> reachableMaterials) {
        if (rawMenu == null || rawMenu.isEmpty()) return List.of();
        Map<Material, Integer> exactUnitPoints = new EnumMap<>(Material.class);
        List<FeastRequest> references = new ArrayList<>(rawMenu);
        if (extraRequests != null) references.addAll(extraRequests);
        for (FeastRequest req : references) {
            if (req.clue()) continue;
            Material material = req.material();
            int batchDiscount = Math.min(25, (req.amount() - 1) * 6);
            int unit =
                    req.amount() == 1
                            ? req.points()
                            : Math.max(85, roundToFive(req.points() - batchDiscount));
            exactUnitPoints.merge(material, unit, Math::min);
        }
        Map<String, Integer> familyMinPoints = buildFamilyMinimums(exactUnitPoints);

        Set<Material> rawSet =
                rawAvailableMaterials == null || rawAvailableMaterials.isEmpty()
                        ? Set.of()
                        : EnumSet.copyOf(rawAvailableMaterials);
        Set<Material> reachableSet =
                reachableMaterials == null || reachableMaterials.isEmpty()
                        ? Set.of()
                        : EnumSet.copyOf(reachableMaterials);
        boolean netheriteToolsReachable =
                !Collections.disjoint(rawSet, FeastRequest.KITCHEN_TOOLS)
                        || !Collections.disjoint(reachableSet, FeastRequest.KITCHEN_TOOLS)
                        || FeastRequest.KITCHEN_TOOLS.stream()
                                .anyMatch(exactUnitPoints::containsKey);

        List<FeastRequest> calibrated = new ArrayList<>(rawMenu.size());
        for (FeastRequest req : rawMenu) {
            if (!req.clue()) {
                calibrated.add(req);
                continue;
            }
            Set<Material> answers = sanitizeAnswers(req.answers(), netheriteToolsReachable);
            int points =
                    req.points() == LEGACY_FLAT_CLUE_POINTS
                            ? estimateCluePoints(
                                    answers, exactUnitPoints, familyMinPoints, rawSet, reachableSet)
                            : req.points();
            calibrated.add(
                    new FeastRequest(
                            req.id(),
                            req.name(),
                            answers,
                            true,
                            req.amount(),
                            points,
                            req.profession(),
                            req.biome()));
        }
        return List.copyOf(calibrated);
    }

    public static Set<Material> sanitizeAnswers(
            Set<Material> answers, boolean netheriteToolsReachable) {
        if (netheriteToolsReachable || answers.size() <= 1) return answers;
        EnumSet<Material> filtered = EnumSet.copyOf(answers);
        filtered.removeAll(FeastRequest.KITCHEN_TOOLS);
        return filtered.isEmpty() ? answers : Set.copyOf(filtered);
    }

    static int estimateCluePoints(
            Set<Material> answers,
            Map<Material, Integer> exactUnitPoints,
            Set<Material> rawAvailable) {
        return estimateCluePoints(
                answers,
                exactUnitPoints,
                buildFamilyMinimums(exactUnitPoints),
                rawAvailable,
                Set.of());
    }

    static int estimateCluePoints(
            Set<Material> answers,
            Map<Material, Integer> exactUnitPoints,
            Map<String, Integer> familyMinPoints,
            Set<Material> rawAvailable,
            Set<Material> reachableAvailable) {
        Set<Material> pool = answers;
        if (reachableAvailable != null && !reachableAvailable.isEmpty()) {
            EnumSet<Material> reachableOnly = EnumSet.noneOf(Material.class);
            for (Material answer : answers)
                if (reachableAvailable.contains(answer)) reachableOnly.add(answer);
            if (reachableOnly.isEmpty()) return LEGACY_FLAT_CLUE_POINTS;
            pool = reachableOnly;
        }
        int easiestBase = Integer.MAX_VALUE;
        for (Material answer : pool) {
            int candidate =
                    rawAvailable.contains(answer)
                            ? RAW_MATERIAL_BASE_POINTS
                            : resolveReferencePoints(answer, exactUnitPoints, familyMinPoints);
            easiestBase = Math.min(easiestBase, candidate);
        }
        if (easiestBase == Integer.MAX_VALUE) easiestBase = LEGACY_FLAT_CLUE_POINTS;
        return roundToFive(Math.clamp(easiestBase + RIDDLE_BONUS_POINTS, 85, 400));
    }

    private static Map<String, Integer> buildFamilyMinimums(
            Map<Material, Integer> exactUnitPoints) {
        Map<String, Integer> minimums = new HashMap<>();
        exactUnitPoints.forEach(
                (material, points) -> {
                    String family = familyOf(material);
                    if (family != null) minimums.merge(family, points, Math::min);
                });
        return minimums;
    }

    private static String familyOf(Material material) {
        String name = material.name();
        if (name.contains("_COPPER")) return null;
        for (String suffix : FAMILY_SUFFIXES) {
            if (name.endsWith(suffix)) return suffix;
        }
        return null;
    }

    private static int resolveReferencePoints(
            Material material,
            Map<Material, Integer> exactUnitPoints,
            Map<String, Integer> familyMinPoints) {
        Integer direct = exactUnitPoints.get(material);
        if (direct != null) return direct;
        String name = material.name();
        if (name.startsWith("WAXED_")) {
            Material unwaxed = Material.getMaterial(name.substring("WAXED_".length()));
            if (unwaxed != null && exactUnitPoints.containsKey(unwaxed))
                return exactUnitPoints.get(unwaxed) + 10;
        }
        for (String oxidation : List.of("EXPOSED_", "WEATHERED_", "OXIDIZED_")) {
            String stripped =
                    name.startsWith("WAXED_" + oxidation)
                            ? name.substring(("WAXED_" + oxidation).length())
                            : name.startsWith(oxidation)
                                    ? name.substring(oxidation.length())
                                    : null;
            if (stripped != null) {
                Material base = Material.getMaterial(stripped);
                if (base != null && exactUnitPoints.containsKey(base))
                    return exactUnitPoints.get(base);
            }
        }
        String family = familyOf(material);
        if (family != null && familyMinPoints.containsKey(family))
            return familyMinPoints.get(family);
        return fallbackCraftedBasePoints(material);
    }

    private static int fallbackCraftedBasePoints(Material material) {
        switch (material) {
            case ANVIL -> {
                return 320;
            }
            case DIAMOND_CHESTPLATE, DIAMOND_BLOCK -> {
                return 300;
            }
            case HOPPER_MINECART, DIAMOND_LEGGINGS -> {
                return 290;
            }
            case CRAFTER, RECOVERY_COMPASS, TNT_MINECART -> {
                return 260;
            }
            case BLAST_FURNACE, END_CRYSTAL -> {
                return 250;
            }
            case COPPER_BULB, COPPER_CHEST, GOLD_BLOCK -> {
                return 240;
            }
            case JUKEBOX, GOLDEN_APPLE, HOPPER, LECTERN, STICKY_PISTON -> {
                return 230;
            }
            case BOOKSHELF,
                    RABBIT_STEW,
                    CROSSBOW,
                    WOLF_ARMOR,
                    TURTLE_HELMET,
                    CHEST_MINECART,
                    MAP,
                    IRON_BLOCK,
                    COPPER_GRATE,
                    CHISELED_COPPER -> {
                return 220;
            }
            case CAULDRON, PISTON, DISPENSER, COMPARATOR, LODESTONE, LEATHER_HORSE_ARMOR -> {
                return 210;
            }
            case CAKE,
                    REDSTONE_LAMP,
                    OBSERVER,
                    DAYLIGHT_DETECTOR,
                    ENDER_EYE,
                    FURNACE_MINECART,
                    WRITABLE_BOOK -> {
                return 200;
            }
            case SADDLE, TNT, GLISTERING_MELON_SLICE, FIELD_MASONED_BANNER_PATTERN -> {
                return 190;
            }
            case COMPASS,
                    CLOCK,
                    SPYGLASS,
                    REPEATER,
                    BOOK,
                    BRICKS,
                    IRON_DOOR,
                    MINECART,
                    DECORATED_POT,
                    CREAKING_HEART,
                    GOLDEN_DANDELION,
                    GOLDEN_CARROT,
                    CHISELED_RESIN_BRICKS,
                    COPPER_LANTERN -> {
                return 180;
            }
            case BREWING_STAND,
                    END_ROD,
                    STONECUTTER,
                    SMITHING_TABLE,
                    ARMOR_STAND,
                    MAGMA_BLOCK,
                    SEA_LANTERN,
                    IRON_TRAPDOOR,
                    LIGHTNING_ROD -> {
                return 170;
            }
            case LANTERN, SHIELD, BUCKET, BEEHIVE, GRINDSTONE, SPECTRAL_ARROW, TARGET -> {
                return 160;
            }
            case SMOKER, CARTOGRAPHY_TABLE, CAMPFIRE, BOW, ITEM_FRAME, PAINTING, NAME_TAG -> {
                return 150;
            }
            case NOTE_BLOCK, DROPPER, FLOWER_POT, MUSHROOM_STEW, BUNDLE, FERMENTED_SPIDER_EYE -> {
                return 140;
            }
            case BEETROOT_SOUP, HONEY_BLOCK, FISHING_ROD, FLETCHING_TABLE, BARREL -> {
                return 130;
            }
            case PUMPKIN_PIE, COOKIE, ARROW, REDSTONE_TORCH, REDSTONE_BLOCK -> {
                return 120;
            }
            case MELON, HAY_BLOCK, COMPOSTER, CHARCOAL -> {
                return 110;
            }
            case BREAD, GLASS, FURNACE, LEVER -> {
                return 100;
            }
            default -> {}
        }
        String name = material.name();
        if (name.startsWith("WOODEN_")
                || name.endsWith("_WOOD")
                || name.endsWith("_HYPHAE")
                || name.endsWith("_DYE")
                || name.endsWith("_PLANKS")
                || material == Material.BONE_MEAL
                || material == Material.BLAZE_POWDER
                || material == Material.SUGAR
                || material == Material.STICK
                || material == Material.CRAFTING_TABLE) return 85;
        if (name.startsWith("STONE_")
                || material == Material.FIREWORK_ROCKET
                || material == Material.DRIED_KELP_BLOCK
                || material == Material.SNOW
                || material == Material.SNOW_BLOCK) return 100;
        if (name.endsWith("_BUNDLE")
                || material == Material.SUSPICIOUS_STEW
                || material == Material.STRAW_BED
                || material == Material.MAGMA_CREAM
                || material == Material.LEAD
                || material == Material.CARROT_ON_A_STICK) return 115;
        if (name.startsWith("LEATHER_")
                || name.startsWith("COPPER_")
                || name.endsWith("_CUSHION")
                || material == Material.FLINT_AND_STEEL
                || material == Material.IRON_CHAIN
                || material == Material.TRAPPED_CHEST) return 145;
        if (name.startsWith("IRON_") || name.endsWith("_HARNESS")) return 175;
        if (name.startsWith("GOLDEN_")) return 190;
        if (name.startsWith("DIAMOND_")) return 240;
        return 120;
    }

    private static int roundToFive(int value) {
        return ((value + 2) / 5) * 5;
    }
}
