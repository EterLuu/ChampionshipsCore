package ink.ziip.championshipscore.games.hotycodydusky.presentation;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.hotycodydusky.runtime.HotyCodyDuskyTeamArea;
import ink.ziip.championshipscore.games.registry.GameModule;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

public class HotyCodyDuskyExpansion extends BaseGamePlaceholder<HotyCodyDuskyTeamArea> {
    public HotyCodyDuskyExpansion(RuntimePlugin championshipsCore) {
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
