package ink.ziip.championshipscore.games.hotycodydusky.mechanics;

import ink.ziip.championshipscore.core.config.GamesConfig;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Survivor awards and dense ranking across all arenas in the same match. */
public final class HotyCodyDuskyScoring {
    private HotyCodyDuskyScoring() {}

    public static int eliminationSurvivorAward(
            int eliminatedPlayers, int wipedTeams, int waveSurvive, int teamWipe) {
        return Math.max(0, eliminatedPlayers) * Math.max(0, waveSurvive)
                + Math.max(0, wipedTeams) * Math.max(0, teamWipe);
    }

    public static Map<UUID, Integer> waveEscapeBonuses(
            Collection<UUID> waveSurvivors,
            Set<UUID> touchedFishThisWave,
            Set<UUID> frenzyPassedThisWave,
            int escapeBonus,
            int frenzyBonus) {
        Map<UUID, Integer> awards = new LinkedHashMap<>();
        for (UUID id : new LinkedHashSet<>(waveSurvivors)) {
            int total = 0;
            if (escapeBonus > 0 && touchedFishThisWave.contains(id)) total += escapeBonus;
            if (frenzyBonus > 0 && frenzyPassedThisWave.contains(id)) total += frenzyBonus;
            if (total > 0) awards.put(id, total);
        }
        return Map.copyOf(awards);
    }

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
