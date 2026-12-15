package ink.ziip.championshipscore.games.parkourtag.presentation;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.parkourtag.ParkourTagManager;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagMatch;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagSession;
import ink.ziip.championshipscore.games.registry.GameModule;

import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class ParkourTagExpansion extends BaseGamePlaceholder<ArenaSlot<ParkourTagConfig>> {
    public ParkourTagExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "parkourtag";
    }

    @Override
    protected ParkourTagManager getManager() {
        return plugin.getGameManager().manager(GameModule.PARKOUR_TAG);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Match-relative placeholders (the requesting player's own match within the area) */

        if (params.startsWith("area_team_") || params.startsWith("area_rival_")) {
            boolean rival = params.startsWith("area_rival_");
            ParkourTagSession parkourTagArea =
                    resolveSession(params, rival ? "area_rival_" : "area_team_", offlinePlayer);
            Player matchPlayer = offlinePlayer.getPlayer();
            if (parkourTagArea == null || matchPlayer == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            ParkourTagMatch match = parkourTagArea.matchOf(matchPlayer);
            ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(matchPlayer);
            if (match == null || team == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            ChampionshipTeam result;
            if (rival) {
                result =
                        team.equals(match.getRight())
                                ? match.getLeft()
                                : team.equals(match.getLeft()) ? match.getRight() : null;
            } else {
                result = team;
            }
            if (result == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return result.getColoredName();
        }

        /* Player required placeholders */

        Player player = offlinePlayer.getPlayer();
        if (player == null) return ScoreMessages.PLACEHOLDER_NONE;
        Location location = player.getLocation();

        if (params.startsWith("area_chaser_")) {
            ParkourTagSession parkourTagArea =
                    resolveSession(params, "area_chaser_", offlinePlayer);
            if (parkourTagArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
            if (championshipTeam == null) return ScoreMessages.PLACEHOLDER_NONE;

            return CoreMessages.formatPlayerName(plugin, player);
        }

        if (params.startsWith("area_escapees_")) {
            ParkourTagSession parkourTagArea =
                    resolveSession(params, "area_escapees_", offlinePlayer);
            if (parkourTagArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }

            return String.valueOf(parkourTagArea.getAreaEscapeesNums(location));
        }

        if (params.startsWith("area_survived_players_")) {
            ParkourTagSession parkourTagArea =
                    resolveSession(params, "area_survived_players_", offlinePlayer);
            if (parkourTagArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }

            return String.valueOf(parkourTagArea.getAreaSurvivedEscapeesNums(location));
        }

        if (params.startsWith("player_role_")) {
            ParkourTagSession parkourTagArea =
                    resolveSession(params, "player_role_", offlinePlayer);
            if (parkourTagArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            if (!parkourTagArea.contains(player.getUniqueId()))
                return ScoreMessages.PLACEHOLDER_PARKOUR_TAG_SPECTATOR;

            if (parkourTagArea.isChaser(player))
                return ScoreMessages.PLACEHOLDER_PARKOUR_TAG_CHASER;
            else return ScoreMessages.PLACEHOLDER_PARKOUR_TAG_ESCAPEE;
        }

        // Placeholder is unknown by the Expansion
        return null;
    }

    private ParkourTagSession resolveSession(String params, String prefix, OfflinePlayer player) {
        return active(resolveArea(params, prefix, player));
    }

    private static ParkourTagSession active(ArenaSlot<ParkourTagConfig> slot) {
        return slot != null && slot.activeSession() instanceof ParkourTagSession session
                ? session
                : null;
    }
}
