package ink.ziip.championshipscore.games.minehunt.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.daily.stats.DailyCombatStats;
import ink.ziip.championshipscore.core.daily.stats.DailyRecordType;
import ink.ziip.championshipscore.minehunt.rules.MineHuntRole;
import ink.ziip.championshipscore.minehunt.rules.MineHuntWinReason;
import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntSettlement;

import java.util.*;

public interface MineHuntResult extends DailyCombatStats {
    MineHuntSettlement settlement();

    default boolean hasOutcome() {
        return settlement() != null;
    }

    default int getTeamScore(ChampionshipTeam team) {
        var result = settlement();
        return result != null
                        && team.getMembers().stream()
                                .map(result.stats()::get)
                                .filter(Objects::nonNull)
                                .anyMatch(stat -> stat.role() == result.winner())
                ? 1
                : 0;
    }

    @Override
    default Map<DailyRecordType, Long> getPlayerTimes(UUID id) {
        var result = settlement();
        if (result == null || result.reason() != MineHuntWinReason.DRAGON_SLAIN) return Map.of();
        var player = result.stats().get(id);
        return player != null && player.role() == MineHuntRole.RUNNER
                ? Map.of(DailyRecordType.MINEHUNT_FASTEST_DRAGON, result.dragonSlainMillis())
                : Map.of();
    }

    default Map<String, Long> getPlayerMetrics(UUID id) {
        var result = settlement();
        if (result == null || !result.stats().containsKey(id)) return Map.of();
        var stat = result.stats().get(id);
        boolean won = stat.role() == result.winner();
        return Map.of(
                "runnerWins",
                won && stat.role() == MineHuntRole.RUNNER ? 1L : 0L,
                "hunterWins",
                won && stat.role() == MineHuntRole.HUNTER ? 1L : 0L,
                "runnerKills",
                (long) stat.runnerKills(),
                "hunterEliminations",
                (long) stat.hunterEliminations());
    }
}
