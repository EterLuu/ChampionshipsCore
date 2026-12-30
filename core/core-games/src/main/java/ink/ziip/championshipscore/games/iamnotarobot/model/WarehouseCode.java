package ink.ziip.championshipscore.games.iamnotarobot.model;

import ink.ziip.championshipscore.games.iamnotarobot.geometry.WarehouseRoom;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public record WarehouseCode(List<Material> stock, List<Digit> digits, int materialReader) {
    public record Digit(Material material, int amount) {}

    public WarehouseCode {
        stock = List.copyOf(stock);
        digits = List.copyOf(digits);
    }

    /**
     * Broad curated pool of iron-pickaxe-mineable solid full blocks (excluding white concrete used
     * for quantity clues, polished deepslate used for rack frames, gravity blocks, block entities,
     * oxidizing copper, and diamond-tier blocks).
     */
    public static final List<Material> STOCK_POOL =
            List.of(
                    Material.AMETHYST_BLOCK,
                    Material.WAXED_COPPER_BLOCK,
                    Material.END_STONE_BRICKS,
                    Material.PRISMARINE,
                    Material.RED_TERRACOTTA,
                    Material.BLUE_CONCRETE,
                    Material.POLISHED_GRANITE,
                    Material.PURPUR_BLOCK,
                    Material.GOLD_BLOCK,
                    Material.EMERALD_BLOCK,
                    Material.CUT_SANDSTONE,
                    Material.LAPIS_BLOCK,
                    Material.BRICKS,
                    Material.WAXED_OXIDIZED_COPPER,
                    Material.YELLOW_TERRACOTTA,
                    Material.DIAMOND_BLOCK,
                    Material.RED_NETHER_BRICKS,
                    Material.LIME_CONCRETE,
                    Material.QUARTZ_BRICKS,
                    Material.ORANGE_GLAZED_TERRACOTTA,
                    Material.DARK_PRISMARINE,
                    Material.CALCITE,
                    Material.CYAN_GLAZED_TERRACOTTA,
                    Material.IRON_BLOCK,
                    // Stone, deepslate, tuff, basalt, sandstone, brick, nether, end & ice variants
                    Material.STONE,
                    Material.COBBLESTONE,
                    Material.MOSSY_COBBLESTONE,
                    Material.STONE_BRICKS,
                    Material.MOSSY_STONE_BRICKS,
                    Material.CRACKED_STONE_BRICKS,
                    Material.CHISELED_STONE_BRICKS,
                    Material.GRANITE,
                    Material.DIORITE,
                    Material.POLISHED_DIORITE,
                    Material.ANDESITE,
                    Material.POLISHED_ANDESITE,
                    Material.COBBLED_DEEPSLATE,
                    Material.DEEPSLATE_BRICKS,
                    Material.DEEPSLATE_TILES,
                    Material.CHISELED_DEEPSLATE,
                    Material.TUFF,
                    Material.POLISHED_TUFF,
                    Material.TUFF_BRICKS,
                    Material.CHISELED_TUFF_BRICKS,
                    Material.MUD_BRICKS,
                    Material.SANDSTONE,
                    Material.CHISELED_SANDSTONE,
                    Material.RED_SANDSTONE,
                    Material.CHISELED_RED_SANDSTONE,
                    Material.CUT_RED_SANDSTONE,
                    Material.PRISMARINE_BRICKS,
                    Material.NETHERRACK,
                    Material.NETHER_BRICKS,
                    Material.CHISELED_NETHER_BRICKS,
                    Material.BLACKSTONE,
                    Material.POLISHED_BLACKSTONE,
                    Material.POLISHED_BLACKSTONE_BRICKS,
                    Material.END_STONE,
                    Material.PURPUR_PILLAR,
                    Material.QUARTZ_BLOCK,
                    Material.QUARTZ_PILLAR,
                    Material.DRIPSTONE_BLOCK,
                    Material.BASALT,
                    Material.POLISHED_BASALT,
                    Material.SMOOTH_BASALT,
                    Material.BONE_BLOCK,
                    Material.PACKED_ICE,
                    Material.BLUE_ICE,
                    // Mineral & waxed copper variants
                    Material.COAL_BLOCK,
                    Material.REDSTONE_BLOCK,
                    Material.RAW_IRON_BLOCK,
                    Material.RAW_COPPER_BLOCK,
                    Material.RAW_GOLD_BLOCK,
                    Material.WAXED_EXPOSED_COPPER,
                    Material.WAXED_WEATHERED_COPPER,
                    Material.WAXED_CUT_COPPER,
                    Material.WAXED_EXPOSED_CUT_COPPER,
                    Material.WAXED_WEATHERED_CUT_COPPER,
                    Material.WAXED_OXIDIZED_CUT_COPPER,
                    Material.WAXED_CHISELED_COPPER,
                    // Terracotta
                    Material.TERRACOTTA,
                    Material.WHITE_TERRACOTTA,
                    Material.ORANGE_TERRACOTTA,
                    Material.MAGENTA_TERRACOTTA,
                    Material.LIGHT_BLUE_TERRACOTTA,
                    Material.LIME_TERRACOTTA,
                    Material.PINK_TERRACOTTA,
                    Material.GRAY_TERRACOTTA,
                    Material.LIGHT_GRAY_TERRACOTTA,
                    Material.CYAN_TERRACOTTA,
                    Material.PURPLE_TERRACOTTA,
                    Material.BLUE_TERRACOTTA,
                    Material.BROWN_TERRACOTTA,
                    Material.GREEN_TERRACOTTA,
                    Material.BLACK_TERRACOTTA,
                    // Glazed terracotta
                    Material.WHITE_GLAZED_TERRACOTTA,
                    Material.MAGENTA_GLAZED_TERRACOTTA,
                    Material.LIGHT_BLUE_GLAZED_TERRACOTTA,
                    Material.YELLOW_GLAZED_TERRACOTTA,
                    Material.LIME_GLAZED_TERRACOTTA,
                    Material.PINK_GLAZED_TERRACOTTA,
                    Material.GRAY_GLAZED_TERRACOTTA,
                    Material.LIGHT_GRAY_GLAZED_TERRACOTTA,
                    Material.PURPLE_GLAZED_TERRACOTTA,
                    Material.BLUE_GLAZED_TERRACOTTA,
                    Material.BROWN_GLAZED_TERRACOTTA,
                    Material.GREEN_GLAZED_TERRACOTTA,
                    Material.RED_GLAZED_TERRACOTTA,
                    Material.BLACK_GLAZED_TERRACOTTA,
                    // Concrete (excluding WHITE_CONCRETE reserved for quantity console stacks)
                    Material.ORANGE_CONCRETE,
                    Material.MAGENTA_CONCRETE,
                    Material.LIGHT_BLUE_CONCRETE,
                    Material.YELLOW_CONCRETE,
                    Material.PINK_CONCRETE,
                    Material.GRAY_CONCRETE,
                    Material.LIGHT_GRAY_CONCRETE,
                    Material.CYAN_CONCRETE,
                    Material.PURPLE_CONCRETE,
                    Material.BROWN_CONCRETE,
                    Material.GREEN_CONCRETE,
                    Material.RED_CONCRETE,
                    Material.BLACK_CONCRETE);

    public static WarehouseCode draw(Random random) {
        var pool = new ArrayList<>(STOCK_POOL);
        Collections.shuffle(pool, random);
        var stock = List.copyOf(pool.subList(0, WarehouseRoom.SLOT_COUNT));
        var targets = new ArrayList<>(stock);
        Collections.shuffle(targets, random);
        var digits = new ArrayList<Digit>();
        for (int i = 0; i < 4; i++) digits.add(new Digit(targets.get(i), 1 + random.nextInt(9)));
        return new WarehouseCode(stock, digits, random.nextBoolean() ? 0 : 3);
    }
}
