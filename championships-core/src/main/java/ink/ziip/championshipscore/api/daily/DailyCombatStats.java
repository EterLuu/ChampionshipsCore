package ink.ziip.championshipscore.api.daily;

import ink.ziip.championshipscore.api.game.lasershowdown.model.LaserShowdownStats;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.UUID;

public interface DailyCombatStats {
    int getTeamScore(ChampionshipTeam team);

    LaserShowdownStats getPlayerCombatStats(UUID id);
}
