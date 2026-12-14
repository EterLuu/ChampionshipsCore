package ink.ziip.championshipscore.api.game.acerace.presentation;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.acerace.runtime.AceRaceArea;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;
import ink.ziip.championshipscore.integration.papi.BaseGamePlaceholder;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class AceRaceExpansion extends BaseGamePlaceholder<AceRaceArea> {
    public AceRaceExpansion(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "acerace";
    }

    @Override
    protected BaseGameInstanceManager<AceRaceArea> getManager() {
        return plugin.getGameManager().manager(GameModule.ACE_RACE);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {
        if (params == null) return null;
        if (params.startsWith("area_finished_players_")) {
            AceRaceArea area = resolveArea(params, "area_finished_players_", offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : String.valueOf(area.getFinishedPlayers().size());
        }
        if (params.startsWith("player_position_")) {
            AceRaceArea area = resolvePlayerArea(params, "player_position_", offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : String.format(
                            "%s/%d",
                            area.getPlayerPositionDisplay(offlinePlayer.getUniqueId()),
                            area.getGamePlayers().size());
        }
        if (params.startsWith("player_lap_times_")) {
            AceRaceArea area = resolvePlayerArea(params, "player_lap_times_", offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : area.getLapDurationsDisplay(offlinePlayer.getUniqueId());
        }
        if (params.startsWith("player_lap_time_")) {
            String remainder = params.substring("player_lap_time_".length());
            int separator = remainder.indexOf('_');
            if (separator <= 0) return ScoreMessages.PLACEHOLDER_NONE;
            int lap;
            try {
                lap = Integer.parseInt(remainder.substring(0, separator));
            } catch (NumberFormatException ignored) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            String prefix = "player_lap_time_" + lap + "_";
            AceRaceArea area = resolvePlayerArea(params, prefix, offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : area.getLapDurationDisplay(offlinePlayer.getUniqueId(), lap);
        }
        if (params.startsWith("player_lap_")) {
            AceRaceArea area = resolvePlayerArea(params, "player_lap_", offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : String.format(
                            "%d/%d",
                            area.getCurrentLap(offlinePlayer.getUniqueId()),
                            area.getGameConfig().getLaps());
        }
        String progressPrefix =
                params.startsWith("player_progress_point_")
                        ? "player_progress_point_"
                        : params.startsWith("player_checkpoint_") ? "player_checkpoint_" : null;
        if (progressPrefix != null) {
            AceRaceArea area = resolvePlayerArea(params, progressPrefix, offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : String.format(
                            "%d/%d",
                            area.getReachedProgressPoint(offlinePlayer.getUniqueId()),
                            area.getProgressPoints().size());
        }
        return null;
    }

    private AceRaceArea resolvePlayerArea(
            String params, String prefix, OfflinePlayer offlinePlayer) {
        if (offlinePlayer == null) return null;
        AceRaceArea area = resolveArea(params, prefix, offlinePlayer);
        Player player = offlinePlayer.getPlayer();
        return area != null
                        && player != null
                        && area.getGamePlayers().contains(player.getUniqueId())
                ? area
                : null;
    }
}
