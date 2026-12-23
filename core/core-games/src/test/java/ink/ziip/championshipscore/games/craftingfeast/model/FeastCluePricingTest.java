package ink.ziip.championshipscore.games.craftingfeast.model;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

class FeastCluePricingTest {
    @Test
    void calibratesLegacyHundredPointCluesAgainstExactMenuAndRawSuppliesAndStripsIssuedTools() {
        List<FeastRequest> rawMenu =
                List.of(
                        new FeastRequest("bread", "面包", Material.BREAD, 1, 100),
                        new FeastRequest("anvil", "铁砧", Material.ANVIL, 1, 320),
                        new FeastRequest("end_crystal", "末影水晶", Material.END_CRYSTAL, 1, 250),
                        new FeastRequest(
                                "clue_055",
                                "用三个铁块做砧面的修理工具",
                                Set.of(Material.ANVIL),
                                true,
                                1,
                                100,
                                null,
                                null),
                        new FeastRequest(
                                "clue_098",
                                "能把饮用型药水酿成喷溅型的粉末",
                                Set.of(Material.GUNPOWDER),
                                true,
                                1,
                                100,
                                null,
                                null),
                        new FeastRequest(
                                "clue_092",
                                "能把草方块铲成土径的工具",
                                Set.of(
                                        Material.WOODEN_SHOVEL,
                                        Material.IRON_SHOVEL,
                                        Material.NETHERITE_SHOVEL),
                                true,
                                1,
                                100,
                                null,
                                null),
                        new FeastRequest(
                                "clue_custom",
                                "自定义定价谜题",
                                Set.of(Material.END_CRYSTAL),
                                true,
                                1,
                                175,
                                null,
                                null));

        List<FeastRequest> calibrated =
                FeastCluePricing.calibrateMenu(rawMenu, List.of(), Set.of(Material.GUNPOWDER));

        FeastRequest anvilClue =
                calibrated.stream()
                        .filter(r -> r.id().equals("clue_055"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(340, anvilClue.points());
        assertEquals(5, anvilClue.tier());

        FeastRequest rawClue =
                calibrated.stream()
                        .filter(r -> r.id().equals("clue_098"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(90, rawClue.points());

        FeastRequest shovelClue =
                calibrated.stream()
                        .filter(r -> r.id().equals("clue_092"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(105, shovelClue.points());
        assertFalse(shovelClue.answers().contains(Material.NETHERITE_SHOVEL));
        assertTrue(shovelClue.answers().contains(Material.WOODEN_SHOVEL));

        FeastRequest customClue =
                calibrated.stream()
                        .filter(r -> r.id().equals("clue_custom"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(175, customClue.points(), "Explicit non-100 overrides must be preserved");
    }

    @Test
    void ignoresUnreachableVariantAnswersWhenReachableSetIsProvided() {
        List<FeastRequest> rawMenu =
                List.of(
                        new FeastRequest("copper_bulb", "铜灯", Material.COPPER_BULB, 1, 240),
                        new FeastRequest(
                                "clue_109",
                                "每次通电都会切换亮灭的铜制方块",
                                Set.of(
                                        Material.COPPER_BULB,
                                        Material.EXPOSED_COPPER_BULB,
                                        Material.OXIDIZED_COPPER_BULB),
                                true,
                                1,
                                100,
                                null,
                                null));

        List<FeastRequest> calibrated =
                FeastCluePricing.calibrateMenu(
                        rawMenu,
                        List.of(),
                        Set.of(Material.RAW_COPPER),
                        Set.of(Material.RAW_COPPER, Material.COPPER_BULB));
        FeastRequest bulbClue =
                calibrated.stream()
                        .filter(r -> r.id().equals("clue_109"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(260, bulbClue.points());
    }

    @Test
    void inheritsWaxedAndColorFamilyPricesAndCapsBatchQuantityDiscounts() {
        List<FeastRequest> rawMenu =
                List.of(
                        new FeastRequest("copper_chest", "铜箱子", Material.COPPER_CHEST, 1, 240),
                        new FeastRequest("white_harness", "白色挽具", Material.WHITE_HARNESS, 1, 200),
                        new FeastRequest("copper_bars", "铜栏杆", Material.COPPER_BARS, 8, 170),
                        new FeastRequest(
                                "clue_210",
                                "铜傀儡会主动从中取出物品去分类整理的金属箱",
                                Set.of(Material.COPPER_CHEST, Material.WAXED_COPPER_CHEST),
                                true,
                                1,
                                100,
                                null,
                                null),
                        new FeastRequest(
                                "clue_201",
                                "能套在快乐恶魂身上载人飞行的骑具",
                                Set.of(Material.WHITE_HARNESS, Material.ORANGE_HARNESS),
                                true,
                                1,
                                100,
                                null,
                                null),
                        new FeastRequest(
                                "clue_258",
                                "六块铜锭横排两行打出的金属栏杆",
                                Set.of(Material.COPPER_BARS, Material.WAXED_COPPER_BARS),
                                true,
                                1,
                                100,
                                null,
                                null));

        Set<Material> reachable =
                Set.of(
                        Material.COPPER_CHEST,
                        Material.WAXED_COPPER_CHEST,
                        Material.WHITE_HARNESS,
                        Material.ORANGE_HARNESS,
                        Material.COPPER_BARS,
                        Material.WAXED_COPPER_BARS);
        List<FeastRequest> calibrated =
                FeastCluePricing.calibrateMenu(rawMenu, List.of(), Set.of(), reachable);

        assertEquals(
                260,
                calibrated.stream()
                        .filter(r -> r.id().equals("clue_210"))
                        .findFirst()
                        .orElseThrow()
                        .points());
        assertEquals(
                220,
                calibrated.stream()
                        .filter(r -> r.id().equals("clue_201"))
                        .findFirst()
                        .orElseThrow()
                        .points());
        assertEquals(
                165,
                calibrated.stream()
                        .filter(r -> r.id().equals("clue_258"))
                        .findFirst()
                        .orElseThrow()
                        .points());
    }
}
