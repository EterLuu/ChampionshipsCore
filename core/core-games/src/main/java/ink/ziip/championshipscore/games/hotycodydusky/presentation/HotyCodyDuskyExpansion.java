package ink.ziip.championshipscore.games.hotycodydusky.presentation;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.hotycodydusky.HotyCodyDuskyManager;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.hotycodydusky.runtime.HotyCodyDuskySession;
import ink.ziip.championshipscore.games.registry.GameModule;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

public class HotyCodyDuskyExpansion extends BaseGamePlaceholder<ArenaSlot<HotyCodyDuskyConfig>> {
    public HotyCodyDuskyExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "hotycodydusky";
    }

    @Override
    protected HotyCodyDuskyManager getManager() {
        return plugin.getGameManager().manager(GameModule.HOTY_CODY_DUSKY);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Non-Player required placeholders */

        if (params.startsWith("area_survived_players_")) {
            HotyCodyDuskySession session =
                    resolveSession(params, "area_survived_players_", offlinePlayer);
            if (session == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(session.getSurvivedPlayerNums());
        }
        if (params.startsWith("area_survived_teams_")) {
            HotyCodyDuskySession session =
                    resolveSession(params, "area_survived_teams_", offlinePlayer);
            if (session == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(session.getSurvivedTeamNums());
        }
        if (params.startsWith("area_cody_holder_")) {
            HotyCodyDuskySession session =
                    resolveSession(params, "area_cody_holder_", offlinePlayer);
            if (session == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            var holders =
                    session.getCodyHolders(
                            offlinePlayer == null ? null : offlinePlayer.getUniqueId());
            if (holders.isEmpty()) return ScoreMessages.PLACEHOLDER_NONE;
            return holders.stream()
                    .map(identity -> CoreMessages.formatPlayerName(plugin, identity))
                    .collect(java.util.stream.Collectors.joining("、"));
        }

        // Placeholder is unknown by the Expansion
        return null;
    }

    private HotyCodyDuskySession resolveSession(
            String params, String prefix, OfflinePlayer player) {
        var slot = resolveArea(params, prefix, player);
        return slot != null && slot.activeSession() instanceof HotyCodyDuskySession session
                ? session
                : null;
    }
}
