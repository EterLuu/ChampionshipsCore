package ink.ziip.championshipscore.games.bingo.task;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.bingo.card.CardSize;
import ink.ziip.championshipscore.games.bingo.task.pool.*;
import ink.ziip.championshipscore.games.bingo.task.pool.Difficulty;
import ink.ziip.championshipscore.games.bingo.task.pool.Dimension;
import ink.ziip.championshipscore.games.bingo.task.pool.TagFilters;
import ink.ziip.championshipscore.games.bingo.task.pool.TaskPool;

import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.*;

class TaskGeneratorTest {
    @Test
    void zeroWeightAppliesToEveryMemberOfAMixedCategoryRegardlessOfOrder() {
        var pool = TaskPool.builder();
        for (int i = 0; i < 9; i++) {
            var easy = new EventTask("eat", "easy-" + i, 1, Dimension.OVERWORLD);
            var hard = new EventTask("eat", "hard-" + i, 1, Dimension.OVERWORLD);
            var category = "food-" + i;
            if (i % 2 == 0) pool.event(hard, Difficulty.HARD, category);
            pool.event(easy, Difficulty.EASY, category);
            if (i % 2 != 0) pool.event(hard, Difficulty.HARD, category);
        }
        var generator =
                new TaskGenerator(
                        pool.build(),
                        TagFilters.EMPTY,
                        new int[] {1, 0, 0, 0, 0},
                        Set.of(),
                        ignored -> false);
        var types = Set.of(TaskData.TaskType.EVENT);
        for (long seed = 1; seed <= 20; seed++) {
            var configured =
                    new TaskGenerator.GeneratorSettings(
                            seed, types, CardSize.X3, Set.of(), Map.of());
            assertTrue(
                    generator.generateCardTasks(configured).stream()
                            .allMatch(task -> ((EventTask) task.data).param().startsWith("easy-")));
            var voted =
                    new TaskGenerator.GeneratorSettings(
                            seed,
                            types,
                            CardSize.X3,
                            Set.of(),
                            Map.of(),
                            new int[] {0, 0, 0, 1, 0},
                            0,
                            false,
                            List.of());
            assertTrue(
                    generator.generateCardTasks(voted).stream()
                            .allMatch(task -> ((EventTask) task.data).param().startsWith("hard-")));
        }
    }

    @Test
    void categoryLimitsApplyAcrossColorAndDimensionPassesAndShortfallsUseEligibleTasks() {
        var pool =
                TaskPool.builder()
                        .item(Material.RED_WOOL, 1, Difficulty.EASY, Dimension.OVERWORLD, "shared")
                        .item(Material.NETHERRACK, 1, Difficulty.EASY, Dimension.NETHER, "shared")
                        .item(Material.BLACKSTONE, Difficulty.EASY, Dimension.NETHER);
        for (int i = 0; i < 7; i++)
            pool.event(
                    new EventTask("eat", "food-" + i, 1, Dimension.OVERWORLD),
                    Difficulty.EASY,
                    null);
        var generator =
                new TaskGenerator(pool.build(), TagFilters.EMPTY, null, Set.of(), ignored -> false);
        var settings =
                new TaskGenerator.GeneratorSettings(
                        42,
                        Set.of(TaskData.TaskType.EVENT, TaskData.TaskType.ITEM),
                        CardSize.X3,
                        Set.of(),
                        Map.of(),
                        null,
                        0.5D,
                        true,
                        List.of());
        var result = generator.generateCardTasks(settings).stream().map(task -> task.data).toList();
        assertEquals(9, new HashSet<>(result).size());
        assertTrue(result.contains(new ItemTask(Material.RED_WOOL)));
        assertFalse(
                result.stream()
                        .anyMatch(
                                task ->
                                        task instanceof ItemTask item
                                                && item.itemType() == Material.NETHERRACK));
        assertFalse(result.contains(new ItemTask(Material.DIRT)));
    }

    @Test
    void insufficientEligibleObjectivesRejectTheCardInsteadOfInsertingPlaceholders() {
        var pool = TaskPool.builder().item(Material.GRAVEL, Difficulty.EASY).build();
        var generator = new TaskGenerator(pool, TagFilters.EMPTY, null, Set.of(), ignored -> false);
        var settings =
                new TaskGenerator.GeneratorSettings(
                        42, Set.of(TaskData.TaskType.ITEM), CardSize.X3, Set.of(), Map.of());
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> generator.generateCardTasks(settings));
        assertTrue(failure.getMessage().contains("requires 9"));
    }

    @Test
    void genesisKeepsTheSelectedCollectObjectiveEvenWhenTheItemIsCraftable() {
        var pool = TaskPool.builder();
        for (int i = 0; i < 8; i++)
            pool.event(
                    new EventTask("eat", "food-" + i, 1, Dimension.OVERWORLD),
                    Difficulty.EASY,
                    null);
        var generator =
                new TaskGenerator(
                        pool.build(),
                        TagFilters.EMPTY,
                        null,
                        Set.of(Material.CRAFTING_TABLE),
                        ignored -> false);
        var selected = new ItemTask(Material.CRAFTING_TABLE);
        for (long seed = 1; seed <= 100; seed++) {
            var settings =
                    new TaskGenerator.GeneratorSettings(
                            seed,
                            Set.of(TaskData.TaskType.EVENT, TaskData.TaskType.ITEM),
                            CardSize.X3,
                            Set.of(),
                            Map.of(),
                            null,
                            0,
                            false,
                            List.of(selected));
            assertTrue(
                    generator.generateCardTasks(settings).stream()
                            .anyMatch(task -> selected.equals(task.data)));
        }
    }

    @Test
    void wildernessBoundShapesShareTheirDyeColorWithExistingObjectives() {
        for (DyeColor color : DyeColor.values()) {
            for (String family :
                    new String[] {
                        "WOOL",
                        "WOOL_SLAB",
                        "WOOL_STAIRS",
                        "CUSHION",
                        "CONCRETE",
                        "CONCRETE_SLAB",
                        "CONCRETE_STAIRS",
                        "BED",
                        "DYE"
                    }) {
                Material material = Material.valueOf(color.name() + "_" + family);
                assertEquals(
                        "color:" + color.name(),
                        TaskGenerator.colorKeyFor(material),
                        material.name());
            }
        }
    }

    @Test
    void strawBedsAndPoplarFoliageDoNotClaimADyeColor() {
        for (Material material :
                new Material[] {
                    Material.STRAW_BED, Material.POPLAR_STAIRS, Material.RED_POPLAR_LEAVES,
                    Material.ORANGE_POPLAR_LEAVES, Material.YELLOW_POPLAR_LEAVES, Material.CANDLE
                }) {
            assertNull(TaskGenerator.colorKeyFor(material), material.name());
        }
    }
}
