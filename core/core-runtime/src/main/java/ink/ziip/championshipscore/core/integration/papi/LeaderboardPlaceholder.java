package ink.ziip.championshipscore.core.integration.papi;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.UUID;

public class LeaderboardPlaceholder extends BasePlaceholder {
    public LeaderboardPlaceholder(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "leaderboard";
    }

    @Override
    public String onRequest(OfflinePlayer offlinePlayer, String params) {
        RankManager rankManager = plugin.getRankManager();

        /* Non-Player required placeholders */

        if (params.startsWith("player_")) {
            try {
                int num = Integer.parseInt(params.replace("player_", ""));

                Map.Entry<UUID, Double> playerEntry =
                        rankManager.getPlayerLeaderboard().get(num - 1);
                return ScoreMessages.RANK_PLAYER_BOARD_ENTRY
                        .replace(
                                "%player%",
                                CoreMessages.formatPlayerName(plugin, playerEntry.getKey()))
                        .replace("%player_point%", LegacyText.formatPoints(playerEntry.getValue()));
            } catch (Exception ignored) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
        }
        if (params.startsWith("team_")) {
            try {
                int num = Integer.parseInt(params.replace("team_", ""));

                Map.Entry<ChampionshipTeam, Double> teamEntry =
                        rankManager.getTeamLeaderboard().get(num - 1);
                return ScoreMessages.RANK_TEAM_BOARD_ENTRY
                        .replace("%team%", teamEntry.getKey().getColoredName())
                        .replace("%team_point%", LegacyText.formatPoints(teamEntry.getValue()));
            } catch (Exception ignored) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
        }

        // Placeholder is unknown by the Expansion
        return null;
    }
}
