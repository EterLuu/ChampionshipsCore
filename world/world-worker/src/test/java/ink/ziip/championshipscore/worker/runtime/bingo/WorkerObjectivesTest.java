package ink.ziip.championshipscore.worker.runtime.bingo;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.platform.bukkit.bingo.presentation.BingoMilestones;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

class WorkerObjectivesTest {

    @Test
    void trackingAndPollingShareHighWaterMarksAndHonorOtherTeamMembersClaims() {
        var objectives =
                new WorkerObjectives(
                        List.of(
                                new BingoTaskSpec(
                                        0,
                                        "craft",
                                        "event",
                                        Map.of("trigger", "craft_unique", "count", "4")),
                                new BingoTaskSpec(
                                        1,
                                        "kill",
                                        "event",
                                        Map.of(
                                                "trigger",
                                                "kill_family",
                                                "param",
                                                "UNDEAD",
                                                "count",
                                                "10"))));
        var player = playerWithInventory();
        var seen = new java.util.ArrayList<String>();
        java.util.function.Consumer<BingoMilestones.Step> record =
                step -> seen.add(step.done() + "/" + step.total());
        objectives.recordDistinct(player, "craft_unique", "LADDER");
        objectives.matchingEvents(player, i -> true, record);
        objectives.matching(player, i -> true, record);
        objectives.recordDistinct(player, "craft_unique", "FURNACE");
        for (int t = 0; t < 10; t++) {
            objectives.recordCount(player, "kill_family:UNDEAD");
            objectives.matchingEvents(player, i -> i == 1, record);
        }
        assertEquals(List.of("1/4", "5/10", "9/10"), seen);
    }

    @Test
    void milestonesResetOnlyWithTheLayoutAndIgnoreIneligibleCells() {
        var specs =
                List.of(
                        new BingoTaskSpec(
                                0,
                                "set",
                                "all_of",
                                Map.of("materials", "TORCH,SOUL_TORCH,STONE,DIRT")),
                        new BingoTaskSpec(
                                1, "coal", "item", Map.of("material", "COAL", "count", "20")));
        var objectives = new WorkerObjectives(specs);
        var contents = new ItemStack[5];
        var player = playerWithInventory(contents);
        var materials = List.of(Material.TORCH, Material.SOUL_TORCH, Material.STONE, Material.DIRT);
        var seen = new java.util.ArrayList<String>();
        java.util.function.Consumer<BingoMilestones.Step> record =
                step -> seen.add(step.done() + "/" + step.total());
        for (int count : List.of(1, 0, 1, 2, 1, 2, 3, 4)) {
            for (int i = 0; i < 4; i++) contents[i] = i < count ? stack(materials.get(i), 1) : null;
            objectives.matching(player, i -> true, record);
        }
        contents[3] = null;
        for (int count : List.of(9, 10, 10, 8, 12, 17, 18, 16, 19, 20)) {
            contents[4] = stack(Material.COAL, count);
            objectives.matching(player, i -> i == 1, record);
        }
        assertEquals(List.of("1/4", "2/4", "3/4", "10/20", "18/20"), seen);
        var next = objectives.nextLayout(specs);
        next.matching(player, i -> false, record);
        assertEquals(5, seen.size());
        next.matching(player, i -> true, record);
        assertEquals("3/4", seen.getLast());
    }

    @Test
    void oneInventoryObservationIncludesTheOffhandAndRequiresEachMemberToReachTheCount() {
        var objectives =
                new WorkerObjectives(
                        List.of(
                                new BingoTaskSpec(
                                        0,
                                        "all:TORCH",
                                        "all_of",
                                        Map.of("materials", "TORCH,SOUL_TORCH", "count", "2")),
                                new BingoTaskSpec(
                                        1,
                                        "item:TORCH",
                                        "item",
                                        Map.of("material", "TORCH", "count", "2"))));
        var reads = new AtomicInteger();
        var contents = new ItemStack[41];
        contents[0] = stack(Material.TORCH, 1);
        contents[1] = stack(Material.TORCH, 1);
        contents[40] = stack(Material.SOUL_TORCH, 1);
        var id = UUID.randomUUID();
        var inventory =
                proxy(
                        PlayerInventory.class,
                        (method, args) -> {
                            assertEquals("getContents", method.getName());
                            reads.incrementAndGet();
                            return contents;
                        });
        var player =
                proxy(
                        Player.class,
                        (method, args) ->
                                switch (method.getName()) {
                                    case "getUniqueId" -> id;
                                    case "getInventory" -> inventory;
                                    default -> throw new AssertionError(method.getName());
                                });
        assertEquals(List.of(), objectives.matching(player, i -> false));
        assertEquals(0, reads.get());
        assertEquals(List.of(1), objectives.matching(player, i -> true));
        assertEquals(1, reads.get());
        contents[40] = stack(Material.SOUL_TORCH, 2);
        assertEquals(List.of(0, 1), objectives.matching(player, i -> true));
        assertEquals(2, reads.get());
    }

    @Test
    void potionCountCombinesPotencyAndDurationButKeepsEffectAndFormSeparate() {
        var objectives =
                new WorkerObjectives(
                        List.of(
                                new BingoTaskSpec(
                                        0,
                                        "strength",
                                        "potion",
                                        Map.of(
                                                "material",
                                                "POTION",
                                                "effect",
                                                "strength",
                                                "count",
                                                "2")),
                                new BingoTaskSpec(
                                        1,
                                        "potion",
                                        "item",
                                        Map.of("material", "POTION", "count", "2"))));
        var first = potion(Material.POTION, PotionType.LONG_STRENGTH);
        var splash = potion(Material.SPLASH_POTION, PotionType.STRENGTH);
        var other = potion(Material.POTION, PotionType.POISON);
        assertEquals(
                List.of(1),
                objectives.matching(playerWithInventory(first, splash, other), i -> true));
        var second = potion(Material.POTION, PotionType.STRONG_STRENGTH);
        assertEquals(
                List.of(0, 1), objectives.matching(playerWithInventory(first, second), i -> true));
    }

    @Test
    void advancementTotalsPreserveEarnedKeysAcrossRemixesAndIgnoreRecipesAndRepeats() {
        var objectives =
                new WorkerObjectives(
                        List.of(
                                new BingoTaskSpec(
                                        0,
                                        "advancements",
                                        "event",
                                        Map.of("trigger", "advancement_count", "count", "2"))));
        var player = playerWithInventory();
        objectives.recordAdvancement(player, advancement("recipes/tools/iron_pickaxe"));
        objectives.recordAdvancement(player, advancement("story/mine_stone"));
        var next = objectives.nextLayout(objectives.tasks());
        next.recordAdvancement(player, advancement("story/mine_stone"));
        assertTrue(next.matching(player, i -> true).isEmpty());
        next.recordAdvancement(player, advancement("story/obtain_armor"));
        assertEquals(List.of(0), next.matching(player, i -> true));
    }

    private static Advancement advancement(String path) {
        return proxy(
                Advancement.class,
                (m, a) -> {
                    assertEquals("key", m.getName());
                    return NamespacedKey.minecraft(path);
                });
    }

    private static ItemStack potion(Material form, PotionType type) {
        var meta =
                proxy(
                        PotionMeta.class,
                        (m, a) -> {
                            assertEquals("getBasePotionType", m.getName());
                            return type;
                        });
        return new ItemStack() {
            @Override
            public Material getType() {
                return form;
            }

            @Override
            public int getAmount() {
                return 1;
            }

            @Override
            public PotionMeta getItemMeta() {
                return meta;
            }
        };
    }

    @Test
    void wildernessBoundFamiliesAcceptEveryColorAndRejectTheOriginalFullBlocks() {
        for (String family :
                new String[] {
                    "WOOL_SLAB", "WOOL_STAIRS", "CUSHION", "CONCRETE_SLAB", "CONCRETE_STAIRS"
                }) {
            String members =
                    java.util.Arrays.stream(org.bukkit.DyeColor.values())
                            .map(color -> color.name() + "_" + family)
                            .collect(java.util.stream.Collectors.joining(","));
            var objectives =
                    new WorkerObjectives(
                            java.util.List.of(
                                    new BingoTaskSpec(
                                            0,
                                            "set:WHITE_" + family,
                                            "item_set",
                                            Map.of("materials", members, "count", "1"))));
            for (String member : members.split(",")) {
                assertEquals(
                        java.util.List.of(0),
                        objectives.matching(
                                playerWithInventory(stack(Material.valueOf(member), 1)),
                                cell -> true),
                        member);
            }
            assertTrue(
                    objectives
                            .matching(
                                    playerWithInventory(stack(Material.WHITE_WOOL, 1)),
                                    cell -> true)
                            .isEmpty());
            assertTrue(
                    objectives
                            .matching(
                                    playerWithInventory(stack(Material.WHITE_CONCRETE, 1)),
                                    cell -> true)
                            .isEmpty());
        }
    }

    @Test
    void mushroomSetNowRequiresTheShelfMushroomAsWell() {
        var objectives =
                new WorkerObjectives(
                        java.util.List.of(
                                new BingoTaskSpec(
                                        0,
                                        "all:RED_MUSHROOM",
                                        "all_of",
                                        Map.of(
                                                "materials",
                                                "RED_MUSHROOM,BROWN_MUSHROOM,SHELF_MUSHROOM"))));
        assertTrue(
                objectives
                        .matching(
                                playerWithInventory(
                                        stack(Material.RED_MUSHROOM, 1),
                                        stack(Material.BROWN_MUSHROOM, 1)),
                                cell -> true)
                        .isEmpty());
        assertEquals(
                java.util.List.of(0),
                objectives.matching(
                        playerWithInventory(
                                stack(Material.RED_MUSHROOM, 1),
                                stack(Material.BROWN_MUSHROOM, 1),
                                stack(Material.SHELF_MUSHROOM, 1)),
                        cell -> true));
    }

    @Test
    void strawBedSleepUsesItsOwnStatisticAndMatchBaseline() {
        var objectives =
                new WorkerObjectives(
                        java.util.List.of(
                                new BingoTaskSpec(
                                        0,
                                        "stat:SLEEP_IN_STRAW_BED",
                                        "statistic",
                                        Map.of("statistic", "SLEEP_IN_STRAW_BED", "target", "1"))));
        UUID id = UUID.randomUUID();
        var strawSleeps = new java.util.concurrent.atomic.AtomicInteger(5);
        Player player =
                proxy(
                        Player.class,
                        (method, args) ->
                                switch (method.getName()) {
                                    case "getUniqueId" -> id;
                                    case "getStatistic" ->
                                            args[0] == org.bukkit.Statistic.SLEEP_IN_STRAW_BED
                                                    ? strawSleeps.get()
                                                    : 100;
                                    default -> defaultValue(method.getReturnType());
                                });
        objectives.captureBaselines(player);
        assertTrue(objectives.matching(player, cell -> true).isEmpty());
        strawSleeps.incrementAndGet();
        assertEquals(java.util.List.of(0), objectives.matching(player, cell -> true));
        assertTrue(objectives.matching(player, cell -> false).isEmpty());
    }

    @Test
    void anyDiscAcceptsEverySupportedDiscAndRejectsFragments() {
        var discs =
                java.util.Arrays.stream(Material.values())
                        .filter(material -> material.name().startsWith("MUSIC_DISC_"))
                        .filter(
                                material ->
                                        ink.ziip.championshipscore.protocol.bingo
                                                .BingoContentCatalog.worker()
                                                .contains("materials", material.name()))
                        .toList();
        WorkerObjectives objectives =
                new WorkerObjectives(
                        java.util.List.of(
                                new BingoTaskSpec(
                                        0,
                                        "set:MUSIC_DISC_CAT",
                                        "item_set",
                                        Map.of(
                                                "materials",
                                                discs.stream()
                                                        .map(Enum::name)
                                                        .collect(
                                                                java.util.stream.Collectors.joining(
                                                                        ",")),
                                                "count",
                                                "1"))));
        assertEquals(22, discs.size());
        for (Material disc : discs) {
            assertEquals(
                    java.util.List.of(0),
                    objectives.matching(playerWithInventory(stack(disc, 1)), cell -> true),
                    disc.name());
        }
        assertTrue(
                objectives
                        .matching(
                                playerWithInventory(stack(Material.DISC_FRAGMENT_5, 9)),
                                cell -> true)
                        .isEmpty());
    }

    @Test
    void anyCollectionRequiresOneVariantToReachTheCount() {
        WorkerObjectives objectives =
                new WorkerObjectives(
                        java.util.List.of(
                                new BingoTaskSpec(
                                        0,
                                        "set:RAW_IRON",
                                        "item_set",
                                        Map.of("materials", "RAW_IRON,RAW_COPPER", "count", "3"))));
        assertTrue(
                objectives
                        .matching(
                                playerWithInventory(
                                        stack(Material.RAW_IRON, 2), stack(Material.RAW_COPPER, 1)),
                                cell -> true)
                        .isEmpty());
        assertEquals(
                java.util.List.of(0),
                objectives.matching(
                        playerWithInventory(stack(Material.RAW_IRON, 3)), cell -> true));
    }

    @Test
    void completedCellsCanBeExcludedBeforeInventoryScanning() {
        WorkerObjectives objectives =
                new WorkerObjectives(
                        java.util.List.of(
                                new BingoTaskSpec(
                                        3,
                                        "jumps",
                                        "statistic",
                                        Map.of("statistic", "JUMP", "target", "2"))));
        var jumps = new java.util.concurrent.atomic.AtomicInteger(50);
        Player player = playerWithStatistic(jumps::get);
        assertTrue(objectives.matching(player, cell -> true).isEmpty());
        jumps.addAndGet(2);

        assertEquals(java.util.List.of(3), objectives.matching(player, cell -> true));
        assertTrue(objectives.matching(player, cell -> cell != 3).isEmpty());
        var next = objectives.nextLayout(objectives.tasks());
        assertTrue(next.matching(player, cell -> true).isEmpty());
        jumps.addAndGet(2);
        next.captureBaselines(player);
        assertEquals(java.util.List.of(3), next.matching(player, cell -> true));
    }

    @Test
    void allOfRequiresTheConfiguredAmountOfEveryMember() {
        WorkerObjectives objectives =
                new WorkerObjectives(
                        java.util.List.of(
                                new BingoTaskSpec(
                                        4,
                                        "all-furnaces",
                                        "all_of",
                                        Map.of("materials", "FURNACE,SMOKER", "count", "2"))));

        assertTrue(
                objectives
                        .matching(
                                playerWithInventory(
                                        stack(Material.FURNACE, 2), stack(Material.SMOKER, 1)),
                                cell -> true)
                        .isEmpty());
        assertEquals(
                java.util.List.of(4),
                objectives.matching(
                        playerWithInventory(stack(Material.FURNACE, 2), stack(Material.SMOKER, 2)),
                        cell -> true));
    }

    @Test
    void eventSignalsAndDistinctProgressAreEvaluatedIndependently() {
        WorkerObjectives objectives =
                new WorkerObjectives(
                        java.util.List.of(
                                new BingoTaskSpec(
                                        5,
                                        "eat-cookie",
                                        "event",
                                        Map.of("trigger", "eat", "param", "COOKIE", "count", "1")),
                                new BingoTaskSpec(
                                        6,
                                        "craft-unique",
                                        "event",
                                        Map.of(
                                                "trigger",
                                                "craft_unique",
                                                "param",
                                                "",
                                                "count",
                                                "2"))));
        Player player = playerWithInventory();

        assertEquals(
                java.util.List.of(5),
                objectives.matchingEventSignal("eat", "cookie", cell -> true));
        assertTrue(objectives.matching(player, cell -> true).isEmpty());
        objectives.recordDistinct(player, "craft_unique", "STONE_PICKAXE");
        objectives.recordDistinct(player, "craft_unique", "STONE_PICKAXE");
        assertTrue(objectives.matching(player, cell -> true).isEmpty());
        objectives.recordDistinct(player, "craft_unique", "FURNACE");
        assertEquals(java.util.List.of(6), objectives.matching(player, cell -> true));
    }

    @Test
    void eventOnlyUpdatesUseConfiguredFoodSetsAndSkipUnrelatedInventoryAndStatistics() {
        var playerId = UUID.randomUUID();
        var player =
                proxy(
                        Player.class,
                        (method, args) -> {
                            assertEquals("getUniqueId", method.getName());
                            return playerId;
                        });
        var food =
                new BingoTaskSpec(
                        2,
                        "fruit",
                        "event",
                        Map.of(
                                "trigger",
                                "eat_all",
                                "param",
                                "FRUIT",
                                "members",
                                "APPLE,GLOW_BERRIES",
                                "count",
                                "2"));
        var objectives =
                new WorkerObjectives(
                        List.of(
                                new BingoTaskSpec(0, "torch", "item", Map.of("material", "TORCH")),
                                new BingoTaskSpec(
                                        1, "jump", "statistic", Map.of("statistic", "JUMP")),
                                food));
        objectives.recordDistinct(player, "eat_unique", "BEETROOT_SOUP");
        objectives.recordDistinct(player, "eat_unique", "APPLE");
        objectives.recordDistinct(player, "eat_unique", "APPLE");
        assertEquals(List.of(), objectives.matchingEvents(player, i -> true));
        assertEquals(List.of(), objectives.matchingEventSignal("eat_all", "FRUIT", i -> true));
        var next = objectives.nextLayout(List.of(food));
        next.recordDistinct(player, "eat_unique", "GLOW_BERRIES");
        assertEquals(List.of(), next.matchingEvents(player, i -> false));
        assertEquals(List.of(2), next.matchingEvents(player, i -> true));
        var other =
                next.nextLayout(
                        List.of(
                                new BingoTaskSpec(
                                        2,
                                        "greens",
                                        "event",
                                        Map.of(
                                                "trigger",
                                                "eat_all",
                                                "param",
                                                "FRUIT",
                                                "members",
                                                "MELON_SLICE,SWEET_BERRIES",
                                                "count",
                                                "2"))));
        assertEquals(List.of(), other.matchingEvents(player, i -> true));
    }

    @Test
    void rejectsUnknownAndCountedOneShotEventsAtCompilation() {
        for (var attrs :
                List.of(
                        Map.of("trigger", "invalid"),
                        Map.of("trigger", "eat", "param", "COOKIE", "count", "2"),
                        Map.of("trigger", "eat_unique", "count", "0"))) {
            var spec = new BingoTaskSpec(0, "invalid", "event", attrs);
            assertThrows(IllegalArgumentException.class, () -> new WorkerObjectives(List.of(spec)));
        }
    }

    @Test
    void uniqueCollectScansAllConfiguredWorkBlocks() {
        WorkerObjectives objectives =
                new WorkerObjectives(
                        java.util.List.of(
                                new BingoTaskSpec(
                                        7,
                                        "work-blocks",
                                        "event",
                                        Map.of(
                                                "trigger", "unique_collect",
                                                "members",
                                                        "CRAFTING_TABLE,FURNACE,BLAST_FURNACE,SMOKER,STONECUTTER,LOOM,CARTOGRAPHY_TABLE",
                                                "count", "7"))));
        assertEquals(
                java.util.List.of(7),
                objectives.matching(
                        playerWithInventory(
                                stack(Material.CRAFTING_TABLE, 1),
                                stack(Material.FURNACE, 1),
                                stack(Material.BLAST_FURNACE, 1),
                                stack(Material.SMOKER, 1),
                                stack(Material.STONECUTTER, 1),
                                stack(Material.LOOM, 1),
                                stack(Material.CARTOGRAPHY_TABLE, 1)),
                        cell -> true));
    }

    @Test
    void unavailableOreVariantDoesNotEraseTheOtherMinedCount() {
        var objectives =
                new WorkerObjectives(
                        List.of(
                                new BingoTaskSpec(
                                        0,
                                        "mine:IRON_ORE",
                                        "statistic",
                                        Map.of(
                                                "statistic",
                                                "MINE_BLOCK",
                                                "material",
                                                "IRON_ORE",
                                                "target",
                                                "2"))));
        var id = UUID.randomUUID();
        var mined = new AtomicInteger(3);
        Player player =
                proxy(
                        Player.class,
                        (method, args) ->
                                switch (method.getName()) {
                                    case "getUniqueId" -> id;
                                    case "getStatistic" -> {
                                        if (args[1] == Material.DEEPSLATE_IRON_ORE)
                                            throw new IllegalArgumentException(
                                                    "secondary statistic unavailable");
                                        yield mined.get();
                                    }
                                    default -> throw new AssertionError(method.getName());
                                });
        objectives.captureBaselines(player);
        mined.incrementAndGet();
        assertEquals(List.of(), objectives.matching(player, cell -> true));
        mined.incrementAndGet();
        assertEquals(List.of(0), objectives.matching(player, cell -> true));
    }

    @Test
    void horseMovementCompensatesStaleStatisticsWithoutAddingBothSources() {
        WorkerObjectives objectives =
                new WorkerObjectives(
                        java.util.List.of(
                                new BingoTaskSpec(
                                        9,
                                        "horse",
                                        "statistic",
                                        Map.of("statistic", "HORSE_ONE_CM", "target", "20000"))));
        Player player = playerWithStatistic(100);
        objectives.captureBaselines(player);
        objectives.riding(
                player,
                org.bukkit.Statistic.HORSE_ONE_CM,
                19999,
                ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel.Source
                        .PLAYER,
                cell -> true);
        assertEquals(java.util.List.of(), objectives.matching(player, cell -> true));
        objectives.riding(
                player,
                org.bukkit.Statistic.HORSE_ONE_CM,
                1,
                ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel.Source
                        .PLAYER,
                cell -> true);
        assertEquals(java.util.List.of(9), objectives.matching(player, cell -> true));
        assertEquals(java.util.List.of(), objectives.matching(player, cell -> false));
        objectives =
                objectives.nextLayout(
                        java.util.List.of(
                                new BingoTaskSpec(
                                        9,
                                        "horse",
                                        "statistic",
                                        Map.of("statistic", "HORSE_ONE_CM", "target", "20000"))));
        assertEquals(java.util.List.of(), objectives.matching(player, cell -> true));
    }

    @Test
    void everyRidingTaskCompletesFromVehicleOrPlayerObservationsWithStaleVanillaStats() {
        for (org.bukkit.Statistic statistic :
                new org.bukkit.Statistic[] {
                    org.bukkit.Statistic.HORSE_ONE_CM, org.bukkit.Statistic.BOAT_ONE_CM,
                    org.bukkit.Statistic.MINECART_ONE_CM, org.bukkit.Statistic.PIG_ONE_CM,
                    org.bukkit.Statistic.STRIDER_ONE_CM, org.bukkit.Statistic.HAPPY_GHAST_ONE_CM,
                    org.bukkit.Statistic.NAUTILUS_ONE_CM
                }) {
            for (var source :
                    ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel.Source
                            .values()) {
                WorkerObjectives objectives =
                        new WorkerObjectives(
                                java.util.List.of(
                                        new BingoTaskSpec(
                                                0,
                                                "riding",
                                                "statistic",
                                                Map.of(
                                                        "statistic",
                                                        statistic.name(),
                                                        "target",
                                                        "10000"))));
                Player player = playerWithStatistic(123);
                objectives.captureBaselines(player);
                assertEquals(
                        List.of(),
                        objectives.riding(player, statistic, 9999, source, cell -> true));
                assertEquals(java.util.List.of(), objectives.matching(player, cell -> true));
                assertEquals(
                        List.of(0), objectives.riding(player, statistic, 1, source, cell -> true));
                assertEquals(
                        java.util.List.of(0),
                        objectives.matching(player, cell -> true),
                        statistic.name());
            }
        }
    }

    @Nested
    class ContentBaseline {
        @Test
        void acceptsMaterialsAndStatisticsAvailableOnTheDeployedWorker() {
            assertDoesNotThrow(
                    () ->
                            new WorkerObjectives(
                                    java.util.List.of(
                                            new BingoTaskSpec(
                                                    0,
                                                    "straw-bed",
                                                    "item",
                                                    Map.of("material", "STRAW_BED")),
                                            new BingoTaskSpec(
                                                    1,
                                                    "straw-sleep",
                                                    "statistic",
                                                    Map.of("statistic", "SLEEP_IN_STRAW_BED")))));
        }

        @ParameterizedTest
        @CsvSource({"item, material, UNKNOWN_MATERIAL", "statistic, statistic, UNKNOWN_STATISTIC"})
        void rejectsUnknownContentBeforeResolvingServerRegistriesOrPlayerProgress(
                String type, String attribute, String value) {
            var failure =
                    assertThrows(
                            IllegalArgumentException.class,
                            () ->
                                    new WorkerObjectives(
                                            java.util.List.of(
                                                    new BingoTaskSpec(
                                                            0,
                                                            "unknown",
                                                            type,
                                                            Map.of(attribute, value)))));
            assertTrue(failure.getMessage().contains("26.3 worker content baseline"));
        }
    }

    private static Player playerWithStatistic(int value) {
        return playerWithStatistic(() -> value);
    }

    private static Player playerWithStatistic(java.util.function.IntSupplier value) {
        UUID playerId = UUID.randomUUID();
        return proxy(
                Player.class,
                (method, args) ->
                        switch (method.getName()) {
                            case "getUniqueId" -> playerId;
                            case "getStatistic" -> value.getAsInt();
                            default -> defaultValue(method.getReturnType());
                        });
    }

    private static Player playerWithInventory(ItemStack... contents) {
        UUID playerId = UUID.randomUUID();
        PlayerInventory inventory =
                proxy(
                        PlayerInventory.class,
                        (method, args) ->
                                switch (method.getName()) {
                                    case "getContents", "getStorageContents" -> contents;
                                    default -> defaultValue(method.getReturnType());
                                });
        return proxy(
                Player.class,
                (method, args) ->
                        switch (method.getName()) {
                            case "getUniqueId" -> playerId;
                            case "getInventory" -> inventory;
                            default -> defaultValue(method.getReturnType());
                        });
    }

    private static ItemStack stack(Material material, int amount) {
        // Paper's public ItemStack constructor needs a live registry. The protected empty
        // constructor
        // lets this headless unit test provide only the two properties the objective scanner reads.
        return new ItemStack() {
            @Override
            public Material getType() {
                return material;
            }

            @Override
            public int getAmount() {
                return amount;
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Invocation invocation) {
        return (T)
                Proxy.newProxyInstance(
                        type.getClassLoader(),
                        new Class<?>[] {type},
                        (ignored, method, args) -> invocation.invoke(method, args));
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0F;
        if (type == double.class) return 0D;
        throw new IllegalArgumentException("Unsupported primitive " + type);
    }

    @FunctionalInterface
    private interface Invocation {
        Object invoke(java.lang.reflect.Method method, Object[] args) throws Throwable;
    }
}
