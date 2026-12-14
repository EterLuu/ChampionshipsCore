package ink.ziip.championshipscore.api.game.dodgebolt.runtime;

import ink.ziip.championshipscore.api.game.dodgebolt.model.DodgeboltSide;

import org.bukkit.*;

import java.util.*;

/** The sides are frozen at admission. Restarting a round revives only that same set of players. */
public final class DodgeboltRoster {
    private final Map<UUID, DodgeboltSide> seats;
    private final Set<UUID> alive = new LinkedHashSet<>();
    private boolean started;

    private DodgeboltRoster(Map<UUID, DodgeboltSide> seats) {
        this.seats = Collections.unmodifiableMap(seats);
    }

    static DodgeboltRoster empty() {
        return new DodgeboltRoster(Map.of());
    }

    public static Optional<DodgeboltRoster> select(
            Collection<UUID> right, Collection<UUID> left, Set<UUID> selected) {
        if (!Collections.disjoint(right, left)) return Optional.empty();
        var seats = new LinkedHashMap<UUID, DodgeboltSide>();
        for (UUID id : right)
            if (selected.isEmpty() || selected.contains(id)) seats.put(id, DodgeboltSide.RIGHT);
        for (UUID id : left)
            if (selected.isEmpty() || selected.contains(id)) seats.put(id, DodgeboltSide.LEFT);
        if (!seats.containsValue(DodgeboltSide.RIGHT)
                || !seats.containsValue(DodgeboltSide.LEFT)
                || !seats.keySet().containsAll(selected)) return Optional.empty();
        return Optional.of(new DodgeboltRoster(seats));
    }

    void startRound() {
        alive.clear();
        alive.addAll(seats.keySet());
        started = true;
    }

    Set<UUID> ids() {
        return seats.keySet();
    }

    List<UUID> alive() {
        return List.copyOf(alive);
    }

    boolean alive(UUID id) {
        return alive.contains(id);
    }

    boolean eliminated(UUID id) {
        return started && seats.containsKey(id) && !alive.contains(id);
    }

    boolean eliminate(UUID id) {
        return alive.remove(id);
    }

    int eliminations() {
        return started ? seats.size() - alive.size() : 0;
    }

    int aliveCount(DodgeboltSide side) {
        int n = 0;
        for (var id : alive) if (sideOf(id) == side) n++;
        return n;
    }

    DodgeboltSide sideOf(UUID id) {
        return seats.get(id);
    }
}
