package ink.ziip.championshipscore.api.game.parkourtag.presentation;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.parkourtag.runtime.ParkourTagArea;
import ink.ziip.championshipscore.api.game.parkourtag.runtime.ParkourTagMatch;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;
import ink.ziip.championshipscore.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class ParkourTagExpansion extends BaseGamePlaceholder<ParkourTagArea> {
    public ParkourTagExpansion(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "parkourtag";
    }

    @Override
    protected BaseGameInstanceManager<ParkourTagArea> getManager() {
        return plugin.getGameManager().manager(GameModule.PARKOUR_TAG);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Match-relative placeholders (the requesting player's own match within the area) */

        if (params.startsWith("area_team_") || params.startsWith("area_rival_")) {
            boolean rival = params.startsWith("area_rival_");
            ParkourTagArea parkourTagArea =
                    resolveArea(params, rival ? "area_rival_" : "area_team_", offlinePlayer);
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
            ParkourTagArea parkourTagArea = resolveArea(params, "area_chaser_", offlinePlayer);
            if (parkourTagArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
            if (championshipTeam == null) return ScoreMessages.PLACEHOLDER_NONE;

            return CoreMessages.formatPlayerName(player);
        }

        if (params.startsWith("area_escapees_")) {
            ParkourTagArea parkourTagArea = resolveArea(params, "area_escapees_", offlinePlayer);
            if (parkourTagArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }

            return String.valueOf(parkourTagArea.getAreaEscapeesNums(location));
        }

        if (params.startsWith("area_survived_players_")) {
            ParkourTagArea parkourTagArea =
                    resolveArea(params, "area_survived_players_", offlinePlayer);
            if (parkourTagArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }

            return String.valueOf(parkourTagArea.getAreaSurvivedEscapeesNums(location));
        }

        if (params.startsWith("player_role_")) {
            ParkourTagArea parkourTagArea = resolveArea(params, "player_role_", offlinePlayer);
            if (parkourTagArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            if (parkourTagArea.notAreaPlayer(player))
                return ScoreMessages.PLACEHOLDER_PARKOUR_TAG_SPECTATOR;

            if (parkourTagArea.isChaser(player))
                return ScoreMessages.PLACEHOLDER_PARKOUR_TAG_CHASER;
            else return ScoreMessages.PLACEHOLDER_PARKOUR_TAG_ESCAPEE;
        }

        // Placeholder is unknown by the Expansion
        return null;
    }
}
