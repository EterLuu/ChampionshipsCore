package ink.ziip.championshipscore.core.daily.queue;

import ink.ziip.championshipscore.core.daily.DailyRules;
import ink.ziip.championshipscore.minehunt.rules.MineHuntPreference;
import ink.ziip.championshipscore.minehunt.rules.MineHuntRole;
import ink.ziip.championshipscore.minehunt.rules.faction.MineHuntFactionPlanner;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;

/** Chooses a population plan before allocating any player sets. */
final class DailyTeamAllocator {
    private DailyTeamAllocator() {}

    static List<Set<UUID>> hunt(
            List<DailyQueue.Group> groups,
            DailyRules rules,
            int ratio,
            Map<UUID, MineHuntPreference> preferences) {
        var players = groups.stream().flatMap(g -> g.players().stream()).toList();
        if (players.size() < Math.max(2, rules.minPlayers())
                || players.size() > rules.maxPlayers()
                || new HashSet<>(players).size() != players.size()) return List.of();
        var sides =
                MineHuntFactionPlanner.plan(
                        players,
                        preferences,
                        groups.stream().<Set<UUID>>map(DailyQueue.Group::players).toList(),
                        ratio,
                        java.util.concurrent.ThreadLocalRandom.current());
        Set<UUID> runners = new LinkedHashSet<>(), hunters = new LinkedHashSet<>();
        for (var id : players) {
            MineHuntRole role = sides.get(id);
            if (role == null) return List.of();
            (role == MineHuntRole.RUNNER ? runners : hunters).add(id);
        }
        if (runners.isEmpty()
                || hunters.isEmpty()
                || runners.size() + hunters.size() != players.size()) return List.of();
        return List.of(runners, hunters);
    }

    /** Laser Showdown parties share queue/exit ownership, but every member fights independently. */
    static List<Set<UUID>> allocate(
            List<DailyQueue.Group> groups, DailyRules rules, GameTypeEnum game) {
        if (game == GameTypeEnum.MineHunt) return hunt(groups, rules, 3, Map.of());
        if (game != GameTypeEnum.LaserShowdown) return allocate(groups, rules);
        List<UUID> players = new ArrayList<>();
        for (DailyQueue.Group group : groups) players.addAll(group.players());
        if (players.size() < rules.minPlayers()
                || players.size() > rules.maxPlayers()
                || new HashSet<>(players).size() != players.size()) return List.of();
        int teamCount = Math.min(rules.teams(), players.size());
        if (teamCount < 2) return List.of();
        Collections.shuffle(players);
        List<Set<UUID>> teams = new ArrayList<>();
        for (int index = 0; index < teamCount; index++) teams.add(new LinkedHashSet<>());
        for (int index = 0; index < players.size(); index++)
            teams.get(index % teamCount).add(players.get(index));
        return teams;
    }

    static List<Set<UUID>> allocate(List<DailyQueue.Group> groups, DailyRules rules) {
        if (groups.isEmpty() || (groups.size() < 2 && rules.minPlayers() > 1)) return List.of();
        Set<UUID> roster = new HashSet<>();
        for (var group : groups) {
            if (group.players().isEmpty() || group.players().size() > rules.teamSize())
                return List.of();
            for (UUID id : group.players()) if (!roster.add(id)) return List.of();
        }
        int players = roster.size();
        if (players < rules.minPlayers() || players > rules.maxPlayers()) return List.of();
        int maximum = Math.min(groups.size(), rules.teams());
        int minimum = Math.max(groups.size() == 1 ? 1 : 2, Math.ceilDiv(players, rules.teamSize()));
        int preferred = Math.min(maximum, Math.max(2, Math.ceilDiv(players, 2)));
        List<DailyQueue.Group> ordered = new ArrayList<>(groups);
        Collections.shuffle(ordered);
        ordered.sort(
                Comparator.comparingInt((DailyQueue.Group group) -> group.players().size())
                        .reversed());
        Comparator<Plan> preference =
                Comparator.comparingInt(Plan::spread)
                        .thenComparingInt(plan -> Math.abs(plan.sizes().size() - preferred))
                        .thenComparingInt(plan -> plan.sizes().size());
        Plan best = null;
        for (int count = minimum; count <= maximum; count++) {
            Plan candidate = plan(ordered, rules.teamSize(), count);
            if (candidate != null && (best == null || preference.compare(candidate, best) < 0))
                best = candidate;
        }
        return best == null ? List.of() : best.materialize(ordered);
    }

    /** Equal-size teams are interchangeable. Remember just the predecessor and chosen slot. */
    private record Plan(List<Integer> sizes, Plan previous, int slot) {
        int spread() {
            return sizes.getLast() - sizes.getFirst();
        }

        List<Set<UUID>> materialize(List<DailyQueue.Group> ordered) {
            List<Set<UUID>> teams = new ArrayList<>();
            for (int i = 0; i < sizes.size(); i++) teams.add(new LinkedHashSet<>());
            Deque<Integer> steps = new ArrayDeque<>();
            for (Plan cursor = this; cursor.previous != null; cursor = cursor.previous)
                steps.push(cursor.slot);
            for (var group : ordered) {
                teams.get(steps.pop()).addAll(group.players());
                teams.sort(Comparator.comparingInt(Set::size));
            }
            return teams;
        }
    }

    private static Plan plan(List<DailyQueue.Group> ordered, int capacity, int count) {
        var initial = new Plan(Collections.nCopies(count, 0), null, -1);
        Map<List<Integer>, Plan> states = Map.of(initial.sizes(), initial);
        for (int index = 0; index < ordered.size(); index++) {
            int size = ordered.get(index).players().size();
            Map<List<Integer>, Plan> next = new HashMap<>();
            for (Plan state : states.values()) {
                var sizes = state.sizes();
                for (int slot = 0; slot < count; slot++) {
                    int current = sizes.get(slot);
                    if (current + size > capacity) break;
                    if (slot > 0 && current == sizes.get(slot - 1)) continue;
                    List<Integer> updated = new ArrayList<>(sizes);
                    updated.set(slot, current + size);
                    updated.sort(null);
                    next.putIfAbsent(updated, new Plan(updated, state, slot));
                }
            }
            if (next.isEmpty()) return null;
            states = next;
        }
        return states.values().stream()
                .filter(plan -> plan.sizes().getFirst() > 0)
                .min(Comparator.comparingInt(Plan::spread))
                .orElse(null);
    }
}
