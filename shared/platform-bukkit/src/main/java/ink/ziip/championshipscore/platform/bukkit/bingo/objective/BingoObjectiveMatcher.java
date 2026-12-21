package ink.ziip.championshipscore.platform.bukkit.bingo.objective;

import ink.ziip.championshipscore.platform.bukkit.bingo.presentation.BingoMilestones;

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

        private boolean matches(BingoItemCounts items, BingoMilestones.Observer observer) {
            int distinct = 0, best = 0;
            for (var material : materials) {
                int amount = items.amount(material, potionEffect);
                if (amount >= (all ? count : 1)) distinct++;
                best = Math.max(best, amount);
            }
            if (all && materials.size() > 1)
                return observer.measure(cellIndex, distinct, materials.size(), true);
            // An item_set still completes with any one stack. Never sum alternatives.
            if (!all && materials.size() > 1 && best < count && count < 8) {
                observer.measure(cellIndex, distinct, materials.size(), true);
                return false;
            }
            return !materials.isEmpty() && observer.measure(cellIndex, best, count, false);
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
            BingoObjectiveProgressTracker progress,
            BingoMilestones.Observer observer) {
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
                            yield item.matches(items, observer);
                        }
                        case Counter counter ->
                                observer.measure(
                                        counter.cellIndex(),
                                        stats.progress(player, counter.target()),
                                        counter.target().amount(),
                                        false);
                        case Event event ->
                                BingoEventObjectiveEvaluator.matches(
                                        player,
                                        event.rule(),
                                        progress,
                                        observer,
                                        event.cellIndex());
                    };
            if (match) matches.add(cell.cellIndex());
        }
        return matches;
    }
}
