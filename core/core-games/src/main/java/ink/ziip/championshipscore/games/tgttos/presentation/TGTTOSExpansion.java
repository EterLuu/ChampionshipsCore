package ink.ziip.championshipscore.games.tgttos.presentation;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.tgttos.TGTTOSManager;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tgttos.runtime.TGTTOSSession;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class TGTTOSExpansion extends BaseGamePlaceholder<ArenaSlot<TGTTOSConfig>> {
    public TGTTOSExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "tgttos";
    }

    @Override
    protected TGTTOSManager getManager() {
        return plugin.getGameManager().manager(GameModule.TGTTOS);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Non-Player required placeholders */

        if (params.startsWith("area_name_")) {
            var slot = resolveArea(params, "area_name_", offlinePlayer);
            if (slot == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return slot.getGameConfig().getAreaName();
        }
        if (params.startsWith("area_player_arrived_")) {
            TGTTOSSession tgttosTeamArea =
                    live(resolveArea(params, "area_player_arrived_", offlinePlayer));
            if (tgttosTeamArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }

            return String.valueOf(tgttosTeamArea.getArrivedPlayerNums());
        }

        /* Player required placeholders */

        Player player = offlinePlayer.getPlayer();
        if (player == null) return ScoreMessages.PLACEHOLDER_NONE;

        if (params.startsWith("player_team_not_arrived_")) {
            TGTTOSSession tgttosTeamArea =
                    live(resolveArea(params, "player_team_not_arrived_", offlinePlayer));
            if (tgttosTeamArea == null || tgttosTeamArea.slot().notAreaPlayer(player)) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(tgttosTeamArea.getPlayerTeamNotArrived(player));
        }

        // Placeholder is unknown by the Expansion
        return null;
    }

    private TGTTOSSession live(ArenaSlot<TGTTOSConfig> slot) {
        return slot == null ? null : (TGTTOSSession) slot.activeSession();
    }
}
