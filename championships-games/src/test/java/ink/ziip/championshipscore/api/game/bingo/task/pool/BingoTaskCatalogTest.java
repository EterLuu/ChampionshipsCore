package ink.ziip.championshipscore.api.game.bingo.task.pool;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.bingo.card.CardSize;
import ink.ziip.championshipscore.api.game.bingo.task.EventTask;
import ink.ziip.championshipscore.api.game.bingo.task.TaskData;
import ink.ziip.championshipscore.api.game.bingo.task.TaskGenerator;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

class BingoTaskCatalogTest {
    @Test
    void eachCatalogIsResolvedOnceButCardStateAndRoundExclusionsRemainIndependent() {
        var builder = TaskPool.builder();
        for (int i = 0; i < 18; i++)
            builder.event(
                    new EventTask("eat", "cell-" + i, 1, Dimension.OVERWORLD),
                    Difficulty.EASY,
                    null);
        var pool = builder.build();
        var tags =
                TagFilters.build(
                        Map.of(
                                "first",
                                java.util.stream.IntStream.range(0, 9)
                                        .mapToObj(i -> "event:eat:cell-" + i)
                                        .toList()),
                        Set.of(),
                        Map.of());
        var scans = new AtomicInteger();
        var generator =
                new TaskGenerator(
                        pool,
                        tags,
                        null,
                        Set.of(),
                        task -> {
                            scans.incrementAndGet();
                            return false;
                        });
        var settings =
                new TaskGenerator.GeneratorSettings(
                        42,
                        Set.of(TaskData.TaskType.EVENT),
                        CardSize.X3,
                        Set.of("first"),
                        Map.of());
        var first = generator.generateCardTasks(settings);
        first.getFirst().setLocked(true);
        var second = generator.generateCardTasks(settings);
        assertEquals(18, scans.get());
        assertEquals(
                first.stream().map(t -> t.data.objectiveId()).toList(),
                second.stream().map(t -> t.data.objectiveId()).toList());
        assertTrue(
                second.stream()
                        .noneMatch(t -> t.isLocked() || tags.tagsOf(t.data).contains("first")));
        assertEquals(9, second.size());
        var capped =
                new TaskGenerator.GeneratorSettings(
                        42,
                        Set.of(TaskData.TaskType.EVENT),
                        CardSize.X3,
                        Set.of(),
                        Map.of("first", 1));
        assertTrue(
                generator.generateCardTasks(capped).stream()
                                .filter(t -> tags.tagsOf(t.data).contains("first"))
                                .count()
                        <= 1);
        assertEquals(18, scans.get());
    }

    @Test
    void reloadingFiltersReplacesGenesisCandidatesAndDoesNotMutateActiveRounds() {
        var pool =
                TaskPool.builder()
                        .item(Material.STONE, Difficulty.EASY)
                        .item(Material.DIRT, Difficulty.EASY)
                        .build();
        var old = new TaskGenerator(pool, TagFilters.EMPTY, null, Set.of(), t -> true);
        var filters =
                TagFilters.build(
                        Map.of("exclude", List.of(pool.entries().getFirst().task().objectiveId())),
                        Set.of("exclude"),
                        Map.of());
        var current = new TaskGenerator(pool, filters, null, Set.of(), t -> false);
        assertTrue(old.isEmpty());
        assertFalse(current.isEmpty());
        assertEquals(List.of(Material.STONE, Material.DIRT), old.genesisItems());
        assertEquals(List.of(Material.DIRT), current.genesisItems());
        assertThrows(UnsupportedOperationException.class, () -> current.genesisItems().clear());
    }
}
