package ink.ziip.championshipscore.platform.bukkit.bingo;

import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.IntPredicate;

/** Evaluate eligible cells in card order, taking at most one inventory snapshot per poll. */
public final class BingoObjectiveMatcher {
    private BingoObjectiveMatcher() {}

    public sealed interface Cell permits Item, Counter, Event, AdvancementCell {
        int cellIndex();
    }

    public record Item(
            int cellIndex, Set<Material> materials, int count, String potionEffect, boolean all)
            implements Cell {
        public Item {
            materials = Set.copyOf(materials);
        }

        private boolean matches(BingoItemCounts items) {
            if (potionEffect != null)
                return items.hasPotion(materials.iterator().next(), potionEffect, count);
            return all ? items.hasAll(materials, count) : items.hasAny(materials, count);
        }
    }

    public record AdvancementCell(
            int cellIndex, String key, org.bukkit.advancement.Advancement advancement)
            implements Cell {}

    public record Counter(BingoStatistics.Target target) implements Cell {
        public int cellIndex() {
            return target.cell();
        }
    }

    public record Event(int cellIndex, BingoEventObjectiveRule rule) implements Cell {}

    public static List<Integer> signals(
            List<Event> cells, String trigger, String param, IntPredicate eligible) {
        if (cells.isEmpty()) return List.of();
        var matches = new ArrayList<Integer>();
        for (var cell : cells)
            if (cell.rule().matchesSignal(trigger, param) && eligible.test(cell.cellIndex()))
                matches.add(cell.cellIndex());
        return matches;
    }

    public static List<Integer> matching(
            Player player,
            IntPredicate eligible,
            List<? extends Cell> cells,
            BingoStatistics stats,
            BingoObjectiveProgressTracker progress) {
        if (cells.isEmpty()) return List.of();
        var matches = new ArrayList<Integer>();
        BingoItemCounts items = null;
        for (var cell : cells) {
            if (!eligible.test(cell.cellIndex())) continue;
            boolean match =
                    switch (cell) {
                        case AdvancementCell advancement -> false;
                        case Item item -> {
                            if (items == null) items = new BingoItemCounts(player);
                            yield item.matches(items);
                        }
                        case Counter counter -> stats.matches(player, counter.target());
                        case Event event ->
                                BingoEventObjectiveEvaluator.matches(
                                        player, event.rule(), progress);
                    };
            if (match) matches.add(cell.cellIndex());
        }
        return matches;
    }
}
