package ink.ziip.championshipscore.api.game.tntrun.presentation;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.tntrun.runtime.TNTRunTeamArea;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;
import ink.ziip.championshipscore.integration.papi.BaseGamePlaceholder;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

public class TNTRunExpansion extends BaseGamePlaceholder<TNTRunTeamArea> {
    public TNTRunExpansion(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "tntrun";
    }

    @Override
    protected BaseGameInstanceManager<TNTRunTeamArea> getManager() {
        return plugin.getGameManager().manager(GameModule.TNT_RUN);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Non-Player required placeholders */

        if (params.startsWith("area_tnt_rain_countdown_")) {
            TNTRunTeamArea tntRunTeamArea =
                    resolveArea(params, "area_tnt_rain_countdown_", offlinePlayer);
            if (tntRunTeamArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            if (tntRunTeamArea.getGameStageEnum() != GameStageEnum.PROGRESS) {
                return String.valueOf(0);
            }

            int timer = tntRunTeamArea.getTimer();
            if (timer >= 120) return String.valueOf(timer - 120);
            if (timer >= 60) return String.valueOf(timer - 60);
            if (timer >= 20) return String.valueOf(timer - 20);

            return String.valueOf(0);
        }
        if (params.startsWith("area_survived_players_")) {
            TNTRunTeamArea tntRunTeamArea =
                    resolveArea(params, "area_survived_players_", offlinePlayer);
            if (tntRunTeamArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(tntRunTeamArea.getSurvivedPlayerNums());
        }

        // Placeholder is unknown by the Expansion
        return null;
    }
}
