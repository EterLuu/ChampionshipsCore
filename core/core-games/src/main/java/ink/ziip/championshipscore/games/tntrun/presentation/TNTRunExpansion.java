package ink.ziip.championshipscore.games.tntrun.presentation;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.tntrun.TNTRunManager;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.games.tntrun.runtime.TNTRunSession;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

public class TNTRunExpansion extends BaseGamePlaceholder<ArenaSlot<TNTRunConfig>> {
    public TNTRunExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "tntrun";
    }

    @Override
    protected TNTRunManager getManager() {
        return plugin.getGameManager().manager(GameModule.TNT_RUN);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Non-Player required placeholders */

        if (params.startsWith("area_tnt_rain_countdown_")) {
            TNTRunSession session =
                    resolveSession(params, "area_tnt_rain_countdown_", offlinePlayer);
            if (session == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return Integer.toString(TNTRunSidebar.rainCountdown(session));
        }
        if (params.startsWith("area_survived_players_")) {
            TNTRunSession session = resolveSession(params, "area_survived_players_", offlinePlayer);
            if (session == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(session.getSurvivedPlayerNums());
        }

        // Placeholder is unknown by the Expansion
        return null;
    }

    private TNTRunSession resolveSession(String params, String prefix, OfflinePlayer player) {
        var slot = resolveArea(params, prefix, player);
        return slot != null && slot.activeSession() instanceof TNTRunSession session
                ? session
                : null;
    }
}
