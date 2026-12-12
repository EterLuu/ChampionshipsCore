package ink.ziip.championshipscore.integration.papi;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.lasershowdown.runtime.LaserShowdownTeamArea;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class LaserShowdownPlaceholder extends BaseGamePlaceholder<LaserShowdownTeamArea> {
    public LaserShowdownPlaceholder(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "lasershowdown";
    }

    @Override
    protected BaseGameInstanceManager<LaserShowdownTeamArea> getManager() {
        return plugin.getGameManager().manager(GameModule.LASER_SHOWDOWN);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        for (int row = 0; row < 2; row++) {
            String prefix = row == 0 ? "area_rank_1_" : "area_rank_2_";
            if (!params.startsWith(prefix)) continue;
            var area = resolveArea(params, prefix, offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : rankRow(area.getCurrentRank(), row);
        }

        if (offlinePlayer == null) return ScoreMessages.PLACEHOLDER_NONE;
        Player player = offlinePlayer.getPlayer();
        if (player == null) return ScoreMessages.PLACEHOLDER_NONE;

        if (params.startsWith("player_individual_kills_")) {
            LaserShowdownTeamArea laserShowdownTeamArea =
                    resolveArea(params, "player_individual_kills_", offlinePlayer);
            if (laserShowdownTeamArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(laserShowdownTeamArea.getPlayerIndividualKills(player));
        }

        // Placeholder is unknown by the Expansion
        return null;
    }

    static String rankRow(java.util.List<String> standings, int row) {
        int start = 2 * row;
        if (start >= standings.size()) return ScoreMessages.PLACEHOLDER_NONE;
        return String.join(" | ", standings.subList(start, Math.min(start + 2, standings.size())));
    }
}
