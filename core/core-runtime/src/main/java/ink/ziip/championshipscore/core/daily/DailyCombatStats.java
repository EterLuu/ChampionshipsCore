package ink.ziip.championshipscore.core.daily;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.Map;
import java.util.UUID;

public interface DailyCombatStats {
    int getTeamScore(ChampionshipTeam team);

    default LaserShowdownStats getPlayerCombatStats(UUID id) {
        return LaserShowdownStats.EMPTY;
    }

    /** Additional counters for this match, summed by metric name per player and map. */
    default Map<String, Long> getPlayerMetrics(UUID id) {
        return Map.of();
    }
}
