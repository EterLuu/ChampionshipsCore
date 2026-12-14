package ink.ziip.championshipscore.api.game.hotycodydusky.presentation;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.hotycodydusky.runtime.HotyCodyDuskyTeamArea;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;
import ink.ziip.championshipscore.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

public class HotyCodyDuskyExpansion extends BaseGamePlaceholder<HotyCodyDuskyTeamArea> {
    public HotyCodyDuskyExpansion(CorePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "hotycodydusky";
    }

    @Override
    protected BaseGameInstanceManager<HotyCodyDuskyTeamArea> getManager() {
        return plugin.getGameManager().manager(GameModule.HOTY_CODY_DUSKY);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Non-Player required placeholders */

        if (params.startsWith("area_survived_players_")) {
            HotyCodyDuskyTeamArea hotyCodyDuskyTeamArea =
                    resolveArea(params, "area_survived_players_", offlinePlayer);
            if (hotyCodyDuskyTeamArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(hotyCodyDuskyTeamArea.getSurvivedPlayerNums());
        }
        if (params.startsWith("area_survived_teams_")) {
            HotyCodyDuskyTeamArea hotyCodyDuskyTeamArea =
                    resolveArea(params, "area_survived_teams_", offlinePlayer);
            if (hotyCodyDuskyTeamArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(hotyCodyDuskyTeamArea.getSurvivedTeamNums());
        }
        if (params.startsWith("area_cody_holder_")) {
            HotyCodyDuskyTeamArea hotyCodyDuskyTeamArea =
                    resolveArea(params, "area_cody_holder_", offlinePlayer);
            if (hotyCodyDuskyTeamArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            var holders =
                    hotyCodyDuskyTeamArea.getCodyHolders(
                            offlinePlayer == null ? null : offlinePlayer.getUniqueId());
            if (holders.isEmpty()) return ScoreMessages.PLACEHOLDER_NONE;
            return holders.stream()
                    .map(identity -> CoreMessages.formatPlayerName(plugin, identity))
                    .collect(java.util.stream.Collectors.joining("、"));
        }

        // Placeholder is unknown by the Expansion
        return null;
    }
}
