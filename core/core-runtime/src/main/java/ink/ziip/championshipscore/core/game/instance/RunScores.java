package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.*;
import java.util.function.Predicate;

/** Membership at start and points belong to one admission, even when its arena is reused. */
final class RunScores {
    private final Map<UUID, Double> points = new LinkedHashMap<>();
    private final Set<UUID> starters = new LinkedHashSet<>();
    private boolean sealed;

    synchronized boolean award(UUID player, double delta) {
        if (sealed) return false;
        points.merge(player, delta, Double::sum);
        return true;
    }

    synchronized void recordStarters(Collection<UUID> roster, Predicate<UUID> online) {
        if (!sealed) roster.stream().filter(online).forEach(starters::add);
    }

    synchronized void seal() {
        sealed = true;
    }

    synchronized Map<UUID, Double> snapshot() {
        return Map.copyOf(points);
    }

    synchronized double points(UUID id) {
        return points.getOrDefault(id, 0D);
    }

    synchronized double total(ChampionshipTeam team) {
        double sum = 0;
        for (UUID id : team.getMembers()) sum += points(id);
        return sum;
    }

    Set<UUID> recipients(
            boolean formal,
            Collection<UUID> roster,
            Predicate<UUID> online,
            Predicate<UUID> registered) {
        Set<UUID> recipients = new LinkedHashSet<>();
        Set<UUID> present;
        synchronized (this) {
            points.forEach(
                    (id, value) -> {
                        if (value != 0) recipients.add(id);
                    });
            if (!formal) return recipients;
            present = new LinkedHashSet<>(starters);
        }
        roster.stream().filter(online).forEach(present::add);
        present.stream().filter(registered).forEach(recipients::add);
        return recipients;
    }
}
