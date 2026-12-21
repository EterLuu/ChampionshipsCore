package ink.ziip.championshipscore.minehunt.rules.faction;

import ink.ziip.championshipscore.minehunt.rules.MineHuntPreference;
import ink.ziip.championshipscore.minehunt.rules.MineHuntRole;

import java.util.*;
import java.util.random.RandomGenerator;

/**
 * Fits both capacities exactly, minimizing split parties before maximizing fulfilled preferences.
 */
public final class MineHuntFactionPlanner {
    private MineHuntFactionPlanner() {}

    public static int runnerCount(int total, int huntersPerRunner) {
        if (total < 2 || huntersPerRunner < 1)
            throw new IllegalArgumentException("Need both factions and a positive ratio");
        return (int)
                Math.clamp(
                        ((long) total + huntersPerRunner) / (1L + huntersPerRunner), 1, total - 1);
    }

    private record Choice(int splits, int score, Choice previous, int runners) {
        boolean betterThan(Choice other, RandomGenerator random) {
            if (other == null || splits != other.splits)
                return other == null || splits < other.splits;
            return score > other.score || score == other.score && random.nextBoolean();
        }
    }

    public static Map<UUID, MineHuntRole> plan(
            List<UUID> ordered,
            Map<UUID, MineHuntPreference> preferences,
            List<Set<UUID>> parties,
            int huntersPerRunner,
            RandomGenerator random) {
        var roster = List.copyOf(ordered);
        int count = runnerCount(roster.size(), huntersPerRunner);
        if (Set.copyOf(roster).size() != roster.size())
            throw new IllegalArgumentException("Duplicate participant");
        var assigned = new HashSet<UUID>();
        var groups = new ArrayList<List<UUID>>();
        for (var party : parties) {
            var members = new ArrayList<UUID>();
            for (var id : roster)
                if (party.contains(id)) {
                    if (!assigned.add(id))
                        throw new IllegalArgumentException("Overlapping parties");
                    members.add(id);
                }
            if (!members.isEmpty()) groups.add(members);
        }
        for (var id : roster) if (!assigned.contains(id)) groups.add(new ArrayList<>(List.of(id)));
        Collections.shuffle(groups, random);

        // For any fixed number of runner seats in a party, a sorted prefix is optimal.
        Choice[] states = new Choice[count + 1];
        states[0] = new Choice(0, 0, null, 0);
        for (var group : groups) {
            Collections.shuffle(group, random);
            group.sort(Comparator.comparingInt(id -> -benefit(preferences, id)));
            Choice[] next = new Choice[count + 1];
            int delta = 0;
            for (int seats = 0; seats <= Math.min(count, group.size()); seats++) {
                if (seats > 0) delta += benefit(preferences, group.get(seats - 1));
                int split = seats > 0 && seats < group.size() ? 1 : 0;
                for (int used = 0; used + seats <= count; used++) {
                    Choice prev = states[used];
                    if (prev == null) continue;
                    var option = new Choice(prev.splits + split, prev.score + delta, prev, seats);
                    if (option.betterThan(next[used + seats], random)) next[used + seats] = option;
                }
            }
            states = next;
        }
        Choice result = states[count];
        var runners = new HashSet<UUID>();
        for (var group : groups.reversed()) {
            runners.addAll(group.subList(0, result.runners));
            result = result.previous;
        }
        var roles = new LinkedHashMap<UUID, MineHuntRole>();
        for (var id : roster)
            roles.put(id, runners.contains(id) ? MineHuntRole.RUNNER : MineHuntRole.HUNTER);
        return Collections.unmodifiableMap(roles);
    }

    private static int benefit(Map<UUID, MineHuntPreference> preferences, UUID id) {
        return switch (preferences.getOrDefault(id, MineHuntPreference.RANDOM)) {
            case RUNNER -> 1;
            case RANDOM -> 0;
            case HUNTER -> -1;
        };
    }
}
