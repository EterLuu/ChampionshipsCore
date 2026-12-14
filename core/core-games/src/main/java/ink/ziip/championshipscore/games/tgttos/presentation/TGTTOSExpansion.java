package ink.ziip.championshipscore.games.tgttos.presentation;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.tgttos.runtime.TGTTOSTeamArea;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class TGTTOSExpansion extends BaseGamePlaceholder<TGTTOSTeamArea> {
    public TGTTOSExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "tgttos";
    }

    @Override
    protected BaseGameInstanceManager<TGTTOSTeamArea> getManager() {
        return plugin.getGameManager().manager(GameModule.TGTTOS);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Non-Player required placeholders */

        if (params.startsWith("area_name_")) {
            TGTTOSTeamArea tgttosTeamArea = resolveArea(params, "area_name_", offlinePlayer);
            if (tgttosTeamArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return tgttosTeamArea.getGameConfig().getAreaName();
        }
        if (params.startsWith("area_player_arrived_")) {
            TGTTOSTeamArea tgttosTeamArea =
                    resolveArea(params, "area_player_arrived_", offlinePlayer);
            if (tgttosTeamArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }

            return String.valueOf(tgttosTeamArea.getArrivedPlayerNums());
        }

        /* Player required placeholders */

        Player player = offlinePlayer.getPlayer();
        if (player == null) return ScoreMessages.PLACEHOLDER_NONE;

        if (params.startsWith("player_team_not_arrived_")) {
            TGTTOSTeamArea tgttosTeamArea =
                    resolveArea(params, "player_team_not_arrived_", offlinePlayer);
            if (tgttosTeamArea == null || tgttosTeamArea.notAreaPlayer(player)) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(tgttosTeamArea.getPlayerTeamNotArrived(player));
        }

        // Placeholder is unknown by the Expansion
        return null;
    }
}
