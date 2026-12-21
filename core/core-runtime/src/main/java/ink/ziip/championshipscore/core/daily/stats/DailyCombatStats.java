package ink.ziip.championshipscore.core.daily.stats;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.Map;
import java.util.UUID;

public interface DailyCombatStats {
    default boolean hasOutcome() {
        return true;
    }

    int getTeamScore(ChampionshipTeam team);

    default LaserShowdownStats getPlayerCombatStats(UUID id) {
        return LaserShowdownStats.EMPTY;
    }

    /** Settlement-only time records, kept out of the additive map counters. */
    default Map<DailyRecordType, Long> getPlayerTimes(UUID id) {
        return Map.of();
    }

    /** Additional counters for this match, summed by metric name per player and map. */
    default Map<String, Long> getPlayerMetrics(UUID id) {
        return Map.of();
    }
}
