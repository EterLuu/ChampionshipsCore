package ink.ziip.championshipscore.games.frosthunter.model;

import java.util.*;
import java.util.random.RandomGenerator;

/** An immutable cycle. Removing any set of teams preserves the survivors' cyclic order. */
public record HuntRing(List<Integer> order) {
    public HuntRing {
        order = List.copyOf(order);
        if (order.size() > 16 || Set.copyOf(order).size() != order.size())
            throw new IllegalArgumentException("Invalid hunt ring");
    }

    public static HuntRing shuffled(Collection<Integer> eligible, RandomGenerator random) {
        var teams = new ArrayList<>(eligible);
        Collections.sort(teams);
        Collections.shuffle(teams, random);
        return new HuntRing(teams);
    }

    public HuntRing without(Collection<Integer> wiped) {
        return new HuntRing(order.stream().filter(team -> !wiped.contains(team)).toList());
    }

    public Integer prey(int team) {
        return adjacent(team, 1);
    }

    public Integer hunter(int team) {
        return adjacent(team, -1);
    }

    private Integer adjacent(int team, int step) {
        int index = order.indexOf(team);
        return index < 0 || order.size() < 2
                ? null
                : order.get(Math.floorMod(index + step, order.size()));
    }

    public boolean opponents(int team, int other) {
        return Objects.equals(prey(team), other) || Objects.equals(hunter(team), other);
    }

    /** Compare end-of-tick snapshots so a chain of wipes yields one notification per survivor. */
    public List<Integer> changedTargetsSince(HuntRing previous) {
        return order.stream().filter(t -> !Objects.equals(previous.prey(t), prey(t))).toList();
    }
}
