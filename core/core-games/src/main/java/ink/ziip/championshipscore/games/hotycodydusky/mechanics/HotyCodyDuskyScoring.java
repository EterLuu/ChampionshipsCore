package ink.ziip.championshipscore.games.hotycodydusky.mechanics;

import ink.ziip.championshipscore.core.config.GamesConfig;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** One whole-instance ranking, retaining Hoty Cody Dusky's existing dense tie ranks and awards. */
public final class HotyCodyDuskyScoring {
    private HotyCodyDuskyScoring() {}

    public static Map<UUID, Integer> rankingBonuses(
            Map<UUID, Long> deathTimes, Collection<UUID> survivors, long endTime) {
        return rankingBonuses(
                deathTimes,
                survivors,
                endTime,
                GamesConfig.defaults().hotyCodyDusky().scoring().rankingBonuses());
    }

    public static Map<UUID, Integer> rankingBonuses(
            Map<UUID, Long> deathTimes,
            Collection<UUID> survivors,
            long endTime,
            java.util.List<Integer> bonuses) {
        Map<UUID, Long> times = new HashMap<>(deathTimes);
        survivors.forEach(id -> times.put(id, endTime));
        Map<UUID, Integer> awards = new LinkedHashMap<>();
        int rank = 0;
        Long previous = null;
        for (var entry :
                times.entrySet().stream()
                        .sorted(Map.Entry.<UUID, Long>comparingByValue().reversed())
                        .toList()) {
            if (!entry.getValue().equals(previous)) {
                rank++;
                previous = entry.getValue();
            }
            int value = rank <= bonuses.size() ? bonuses.get(rank - 1) : 0;
            if (value > 0) awards.put(entry.getKey(), value);
        }
        return Map.copyOf(awards);
    }
}
