package ink.ziip.championshipscore.games.buildmart.presentation;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.games.buildmart.BuildMartManager;
import ink.ziip.championshipscore.games.buildmart.blueprint.BuildMartBlueprint;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.buildmart.runtime.BuildMartSession;
import ink.ziip.championshipscore.games.buildmart.state.TeamBuildState;
import ink.ziip.championshipscore.games.registry.GameModule;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class BuildMartExpansion extends BaseGamePlaceholder<ArenaSlot<BuildMartConfig>> {
    public BuildMartExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "buildmart";
    }

    @Override
    protected BuildMartManager getManager() {
        return plugin.getGameManager().manager(GameModule.BUILD_MART);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {
        if (params.startsWith("area_golden_blueprint_")) {
            BuildMartSession area = resolveSession(params, "area_golden_blueprint_", offlinePlayer);
            BuildMartBlueprint blueprint = area == null ? null : area.getCurrentGolden();
            return blueprint == null ? ScoreMessages.PLACEHOLDER_NONE : blueprint.getDisplayName();
        }
        if (params.startsWith("area_golden_countdown_")) {
            BuildMartSession area = resolveSession(params, "area_golden_countdown_", offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : String.valueOf(area.goldenSecondsRemaining());
        }
        if (params.startsWith("player_completed_builds_")) {
            TeamBuildState state =
                    resolvePlayerTeamState(params, "player_completed_builds_", offlinePlayer);
            return state == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : String.valueOf(state.getCompletedCount());
        }
        if (params.startsWith("player_total_stars_")) {
            TeamBuildState state =
                    resolvePlayerTeamState(params, "player_total_stars_", offlinePlayer);
            return state == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : String.valueOf(state.getTotalStars());
        }
        return null;
    }

    private TeamBuildState resolvePlayerTeamState(
            String params, String prefix, OfflinePlayer offlinePlayer) {
        BuildMartSession area = resolveSession(params, prefix, offlinePlayer);
        Player player = offlinePlayer.getPlayer();
        if (area == null || player == null || area.slot().notAreaPlayer(player)) return null;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        return team == null ? null : area.teamStateOf(team);
    }

    private BuildMartSession resolveSession(String params, String prefix, OfflinePlayer player) {
        var slot = resolveArea(params, prefix, player);
        return slot != null && slot.activeSession() instanceof BuildMartSession session
                ? session
                : null;
    }
}
