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

    public record WaveKey(long generation, int number) {}

    /** Each wave pays at most one survival award and one team-wipe award across all basins. */
    public static final class Settlement {
        private WaveKey current;
        private boolean settled;
        private boolean elimination, wipe;

        public void begin(WaveKey key) {
            if (key.equals(current)) return;
            current = key;
            settled = elimination = wipe = false;
        }

        public void record(WaveKey key, int eliminatedPlayers, int wipedTeams) {
            if (!key.equals(current) || settled) return;
            elimination |= eliminatedPlayers > 0;
            wipe |= wipedTeams > 0;
        }

        public java.util.OptionalInt settle(WaveKey key, int survive, int teamWipe) {
            if (!key.equals(current) || settled) return java.util.OptionalInt.empty();
            settled = true;
            return java.util.OptionalInt.of(
                    (elimination ? Math.max(0, survive) : 0) + (wipe ? Math.max(0, teamWipe) : 0));
        }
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
