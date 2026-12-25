package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot;

import java.util.*;
import java.util.function.Predicate;

/**
 * One round's actual starters and atomic elimination batches; no Bukkit or persistent team state.
 */
final class RiptideRoundLedger {
    private final GamesConfigSnapshot.RiptideRushScoring scoring;

    RiptideRoundLedger() {
        this(GamesConfig.defaults().riptideRush().scoring());
    }

    RiptideRoundLedger(GamesConfigSnapshot.RiptideRushScoring scoring) {
        this.scoring = scoring;
    }

    private final Set<UUID> alive = new LinkedHashSet<>();
    private final Set<UUID> pending = new LinkedHashSet<>();
    private final List<List<UUID>> groups = new ArrayList<>();

    private int starters = -1;

    /** The registered roster remains available for recovery and the next round. */
    void start(Collection<UUID> registered, Predicate<UUID> present) {
        clear();
        for (UUID id : registered) if (present.test(id)) alive.add(id);
        starters = alive.size();
    }

    int total(int registered) {
        return starters < 0 ? registered : starters;
    }

    int remaining(int registered) {
        return starters < 0 ? registered : alive.size();
    }

    boolean out(UUID id) {
        return starters >= 0 && !alive.contains(id);
    }

    boolean exhausted() {
        return starters >= 0 && alive.isEmpty();
    }

    /** Loss of eligibility is not a ranked death or a last-survivor tie. */
    void retainEligible(Predicate<UUID> eligible) {
        alive.removeIf(eligible.negate());
    }

    void eliminate(Collection<UUID> candidates) {
        for (UUID player : candidates) if (alive.remove(player)) pending.add(player);
    }

    /** All deaths since the last course tick share a rank and cannot score off one another. */
    Map<UUID, Integer> flush() {
        if (pending.isEmpty()) return Map.of();
        int points = pending.size() * scoring.eliminationStep();
        Map<UUID, Integer> awards = new LinkedHashMap<>();
        alive.forEach(player -> awards.put(player, points));
        groups.add(List.copyOf(pending));
        pending.clear();
        return Map.copyOf(awards);
    }

    Map<UUID, Integer> placementBonuses() {
        if (!pending.isEmpty())
            throw new IllegalStateException("Flush eliminations before settlement");
        return RiptideRushScoring.placementBonuses(alive, groups, scoring.placementBonuses());
    }

    Collection<UUID> winners() {
        if (!pending.isEmpty())
            throw new IllegalStateException("Flush eliminations before settlement");
        return !alive.isEmpty()
                ? List.copyOf(alive)
                : groups.isEmpty() ? List.of() : groups.getLast();
    }

    void clear() {
        starters = -1;
        alive.clear();
        pending.clear();
        groups.clear();
    }
}
