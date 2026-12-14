package ink.ziip.championshipscore.api.game.skyisland.presentation;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.skyisland.SkyIslandManager;
import ink.ziip.championshipscore.api.game.skyisland.runtime.SkyIslandArea;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;
import ink.ziip.championshipscore.integration.papi.BaseGamePlaceholder;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class SkyIslandExpansion extends BaseGamePlaceholder<SkyIslandArea> {
    private final GameModule<SkyIslandManager> module;

    public SkyIslandExpansion(
            ChampionshipsCore championshipsCore, GameModule<SkyIslandManager> module) {
        super(championshipsCore);
        this.module = module;
    }

    @Override
    public @NotNull String getIdentifier() {
        return module.game().commandName();
    }

    @Override
    protected BaseGameInstanceManager<SkyIslandArea> getManager() {
        return plugin.getGameManager().manager(module);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Non-Player required placeholders */

        if (params.startsWith("area_survived_players_")) {
            SkyIslandArea area = resolveArea(params, "area_survived_players_", offlinePlayer);
            if (area == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(area.getSurvivedPlayerNums());
        }
        if (params.startsWith("area_survived_teams_")) {
            SkyIslandArea area = resolveArea(params, "area_survived_teams_", offlinePlayer);
            if (area == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(area.countSurvivingTeams());
        }

        /* Player required placeholders */

        Player player = offlinePlayer.getPlayer();
        if (player == null) return ScoreMessages.PLACEHOLDER_NONE;

        if (params.startsWith("player_border_distance_")) {
            SkyIslandArea area = resolveArea(params, "player_border_distance_", offlinePlayer);
            if (area == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            if (area.getGameStageEnum() != GameStageEnum.PROGRESS) {
                return String.valueOf(0);
            }

            return String.valueOf(area.getPlayerBorderDistance(player));
        }

        // Placeholder is unknown by the Expansion
        return null;
    }
}
