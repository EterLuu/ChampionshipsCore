package ink.ziip.championshipscore.games.lasershowdown.presentation;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.games.lasershowdown.LaserShowdownManager;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.lasershowdown.runtime.LaserShowdownSession;
import ink.ziip.championshipscore.games.registry.GameModule;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class LaserShowdownExpansion extends BaseGamePlaceholder<ArenaSlot<LaserShowdownConfig>> {
    public LaserShowdownExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "lasershowdown";
    }

    @Override
    protected LaserShowdownManager getManager() {
        return plugin.getGameManager().manager(GameModule.LASER_SHOWDOWN);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        for (int row = 0; row < 2; row++) {
            String prefix = row == 0 ? "area_rank_1_" : "area_rank_2_";
            if (!params.startsWith(prefix)) continue;
            var area = resolveSession(params, prefix, offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : rankRow(area.getCurrentRank(), row);
        }

        if (offlinePlayer == null) return ScoreMessages.PLACEHOLDER_NONE;
        Player player = offlinePlayer.getPlayer();
        if (player == null) return ScoreMessages.PLACEHOLDER_NONE;

        if (params.startsWith("player_individual_kills_")) {
            LaserShowdownSession session =
                    resolveSession(params, "player_individual_kills_", offlinePlayer);
            if (session == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return String.valueOf(session.getPlayerIndividualKills(player));
        }

        // Placeholder is unknown by the Expansion
        return null;
    }

    public static String rankRow(java.util.List<String> standings, int row) {
        int start = 2 * row;
        if (start >= standings.size()) return ScoreMessages.PLACEHOLDER_NONE;
        return String.join(" | ", standings.subList(start, Math.min(start + 2, standings.size())));
    }

    private LaserShowdownSession resolveSession(
            String params, String prefix, OfflinePlayer player) {
        var slot = resolveArea(params, prefix, player);
        return slot != null && slot.activeSession() instanceof LaserShowdownSession session
                ? session
                : null;
    }
}
