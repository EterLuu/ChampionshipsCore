package ink.ziip.championshipscore.core.daily.queue;

import ink.ziip.championshipscore.core.daily.DailyGameRegistry;
import ink.ziip.championshipscore.core.daily.DailyRules;
import ink.ziip.championshipscore.core.daily.queue.DailyQueue.Group;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;

/** Equal loads are interchangeable. For each reachable packing keep the oldest roster. */
final class DailySelection {
    private DailySelection() {}

    static List<Group> fill(List<Group> groups, int limit) {
        return search(groups, limit, 1, limit, 1, 1);
    }

    static List<Group> choose(List<Group> groups, DailyRules rules, GameTypeEnum game) {
        boolean split = game == GameTypeEnum.MineHunt || game == GameTypeEnum.LaserShowdown;
        int minimum =
                DailyGameRegistry.hasEnoughQueueGroups(game, 1)
                                && (split || rules.minPlayers() == 1)
                        ? 1
                        : 2;
        return search(
                groups,
                rules.maxPlayers(),
                split ? 1 : rules.teams(),
                split ? rules.maxPlayers() : rules.teamSize(),
                minimum,
                Math.max(split ? 2 : 1, rules.minPlayers()));
    }

    private record Packing(List<Integer> loads, int parties) {}

    private static List<Group> search(
            List<Group> groups, int limit, int teams, int capacity, int minGroups, int minimum) {
        if (limit < minimum || groups.size() < minGroups) return List.of();
        Map<Packing, BitSet> states = new HashMap<>();
        states.put(
                new Packing(Collections.nCopies(Math.min(teams, groups.size()), 0), 0),
                new BitSet());
        int best = minimum - 1;
        BitSet selection = new BitSet();
        for (int i = 0; i < groups.size(); i++) {
            int size = groups.get(i).players().size();
            var next = new HashMap<>(states);
            for (var entry : states.entrySet()) {
                var loads = entry.getKey().loads;
                int total = loads.stream().mapToInt(Integer::intValue).sum() + size;
                if (total > limit) continue;
                for (int slot = 0; slot < loads.size(); slot++) {
                    int value = loads.get(slot);
                    if (value + size > capacity) break;
                    if (slot > 0 && loads.get(slot - 1) == value) continue;
                    var updated = new ArrayList<>(loads);
                    updated.set(slot, value + size);
                    updated.sort(null);
                    var key = new Packing(updated, Math.min(minGroups, entry.getKey().parties + 1));
                    var chosen = (BitSet) entry.getValue().clone();
                    chosen.set(i);
                    if (!older(chosen, next.get(key))) continue;
                    next.put(key, chosen);
                    if (key.parties == minGroups
                            && total >= minimum
                            && (total > best || total == best && older(chosen, selection))) {
                        best = total;
                        selection = chosen;
                    }
                }
            }
            states = next;
            if (best == limit && selection.nextClearBit(0) > i) break;
        }
        return selection.stream().mapToObj(groups::get).toList();
    }

    private static boolean older(BitSet a, BitSet b) {
        if (b == null) return true;
        var delta = (BitSet) a.clone();
        delta.xor(b);
        int first = delta.nextSetBit(0);
        return first >= 0 && a.get(first);
    }
}
