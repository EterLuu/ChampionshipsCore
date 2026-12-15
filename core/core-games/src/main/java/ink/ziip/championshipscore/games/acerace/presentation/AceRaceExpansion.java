package ink.ziip.championshipscore.games.acerace.presentation;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.games.acerace.AceRaceManager;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.acerace.runtime.AceRaceSession;
import ink.ziip.championshipscore.games.registry.GameModule;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class AceRaceExpansion extends BaseGamePlaceholder<ArenaSlot<AceRaceConfig>> {
    public AceRaceExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "acerace";
    }

    @Override
    protected AceRaceManager getManager() {
        return plugin.getGameManager().manager(GameModule.ACE_RACE);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {
        if (params == null) return null;
        if (params.startsWith("area_finished_players_")) {
            AceRaceSession area = resolveSession(params, "area_finished_players_", offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : String.valueOf(area.getFinishedPlayers().size());
        }
        if (params.startsWith("player_position_")) {
            AceRaceSession area = resolvePlayerArea(params, "player_position_", offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : AceRaceSidebar.position(area, offlinePlayer.getUniqueId());
        }
        if (params.startsWith("player_lap_times_")) {
            AceRaceSession area = resolvePlayerArea(params, "player_lap_times_", offlinePlayer);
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
            AceRaceSession area = resolvePlayerArea(params, prefix, offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : area.getLapDurationDisplay(offlinePlayer.getUniqueId(), lap);
        }
        if (params.startsWith("player_lap_")) {
            AceRaceSession area = resolvePlayerArea(params, "player_lap_", offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : AceRaceSidebar.lap(area, offlinePlayer.getUniqueId());
        }
        String progressPrefix =
                params.startsWith("player_progress_point_")
                        ? "player_progress_point_"
                        : params.startsWith("player_checkpoint_") ? "player_checkpoint_" : null;
        if (progressPrefix != null) {
            AceRaceSession area = resolvePlayerArea(params, progressPrefix, offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : AceRaceSidebar.checkpoint(area, offlinePlayer.getUniqueId());
        }
        return null;
    }

    private AceRaceSession resolvePlayerArea(
            String params, String prefix, OfflinePlayer offlinePlayer) {
        if (offlinePlayer == null) return null;
        AceRaceSession area = resolveSession(params, prefix, offlinePlayer);
        Player player = offlinePlayer.getPlayer();
        return area != null && player != null && area.participants().contains(player.getUniqueId())
                ? area
                : null;
    }

    private AceRaceSession resolveSession(String params, String prefix, OfflinePlayer player) {
        return active(resolveArea(params, prefix, player));
    }

    private static AceRaceSession active(ArenaSlot<AceRaceConfig> slot) {
        return slot != null && slot.activeSession() instanceof AceRaceSession session
                ? session
                : null;
    }
}
