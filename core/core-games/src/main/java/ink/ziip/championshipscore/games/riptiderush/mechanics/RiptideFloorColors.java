package ink.ziip.championshipscore.games.riptiderush.mechanics;

import net.kyori.adventure.text.format.TextColor;

import org.bukkit.Material;

/**
 * Rounded mean of the 16x16 top-face sRGB pixels in vanilla 26.3, before lighting. Logs, basalt and
 * blackstone use the end texture. Waxed copper uses the unwaxed model.
 */
public final class RiptideFloorColors {
    private RiptideFloorColors() {}

    public static TextColor color(Material material) {
        int rgb =
                switch (material) {
                    case COAL_ORE -> 0x6A6A69;
                    case IRON_ORE -> 0x88817B;
                    case COPPER_ORE -> 0x7D7E78;
                    case GOLD_ORE -> 0x91866B;
                    case REDSTONE_ORE -> 0x8C6E6E;
                    case LAPIS_ORE -> 0x6B768D;
                    case DIAMOND_ORE -> 0x798D8D;
                    case EMERALD_ORE -> 0x6C8874;
                    case OAK_LOG -> 0x977A49;
                    case SPRUCE_LOG -> 0x6D502F;
                    case BIRCH_LOG -> 0xC1B387;
                    case JUNGLE_LOG -> 0x966D47;
                    case ACACIA_LOG -> 0x975937;
                    case DARK_OAK_LOG -> 0x442D16;
                    case MANGROVE_LOG -> 0x67312A;
                    case CHERRY_LOG -> 0xB98D89;
                    case NETHERRACK -> 0x622626;
                    case SOUL_SOIL -> 0x4C3A2F;
                    case BASALT -> 0x515156;
                    case BLACKSTONE -> 0x2A242A;
                    case NETHER_BRICKS -> 0x2C161A;
                    case RED_NETHER_BRICKS -> 0x460709;
                    case NETHER_QUARTZ_ORE -> 0x76423E;
                    case NETHER_GOLD_ORE -> 0x73372A;
                    case WAXED_COPPER_BLOCK -> 0xC06C50;
                    case WAXED_EXPOSED_COPPER -> 0xA17E68;
                    case WAXED_WEATHERED_COPPER -> 0x6C996E;
                    case WAXED_OXIDIZED_COPPER -> 0x52A385;
                    case WAXED_CUT_COPPER -> 0xBF6B51;
                    case WAXED_EXPOSED_CUT_COPPER -> 0x9B7A65;
                    case WAXED_WEATHERED_CUT_COPPER -> 0x6D916C;
                    case WAXED_OXIDIZED_CUT_COPPER -> 0x509A7E;
                    case WAXED_CHISELED_COPPER -> 0xB8654A;
                    case WAXED_EXPOSED_CHISELED_COPPER -> 0x9B7765;
                    case WAXED_WEATHERED_CHISELED_COPPER -> 0x69976F;
                    case WAXED_OXIDIZED_CHISELED_COPPER -> 0x54A284;
                    case OAK_PLANKS -> 0xA2834F;
                    case SPRUCE_PLANKS -> 0x735531;
                    case BIRCH_PLANKS -> 0xC0AF79;
                    case JUNGLE_PLANKS -> 0xA07351;
                    case ACACIA_PLANKS -> 0xA85A32;
                    case DARK_OAK_PLANKS -> 0x432B14;
                    case MANGROVE_PLANKS -> 0x763631;
                    case CHERRY_PLANKS -> 0xE3B3AD;
                    case BAMBOO_PLANKS -> 0xC1AD50;
                    case CRIMSON_PLANKS -> 0x653147;
                    case WARPED_PLANKS -> 0x2B6963;
                    case STONE -> 0x7E7E7E;
                    case ANDESITE -> 0x888889;
                    case POLISHED_ANDESITE -> 0x848786;
                    case STONE_BRICKS -> 0x7A7A7A;
                    case CRACKED_STONE_BRICKS -> 0x767676;
                    case CHISELED_STONE_BRICKS -> 0x787778;
                    case COBBLESTONE -> 0x807F80;
                    case MOSSY_COBBLESTONE -> 0x6E775F;
                    case MOSSY_STONE_BRICKS -> 0x737969;
                    case WHITE_TERRACOTTA -> 0xD2B2A1;
                    case ORANGE_TERRACOTTA -> 0xA25426;
                    case MAGENTA_TERRACOTTA -> 0x96586D;
                    case LIGHT_BLUE_TERRACOTTA -> 0x716D8A;
                    case YELLOW_TERRACOTTA -> 0xBA8523;
                    case LIME_TERRACOTTA -> 0x687635;
                    case PINK_TERRACOTTA -> 0xA24E4F;
                    case GRAY_TERRACOTTA -> 0x3A2A24;
                    case LIGHT_GRAY_TERRACOTTA -> 0x876B62;
                    case CYAN_TERRACOTTA -> 0x575B5B;
                    case PURPLE_TERRACOTTA -> 0x764656;
                    case BLUE_TERRACOTTA -> 0x4A3C5B;
                    case BROWN_TERRACOTTA -> 0x4D3324;
                    case GREEN_TERRACOTTA -> 0x4C532A;
                    case RED_TERRACOTTA -> 0x8F3D2F;
                    case BLACK_TERRACOTTA -> 0x251710;

                    default ->
                            throw new IllegalArgumentException(
                                    "Unsupported floor material: " + material);
                };
        return TextColor.color(rgb);
    }
}
