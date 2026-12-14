package ink.ziip.championshipscore.api.game.parkourwarrior.presentation;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.parkourwarrior.runtime.ParkourTally;
import ink.ziip.championshipscore.api.game.parkourwarrior.runtime.ParkourWarriorTeamArea;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;
import ink.ziip.championshipscore.integration.papi.BaseGamePlaceholder;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

import java.util.function.ToIntFunction;

public class ParkourWarriorExpansion extends BaseGamePlaceholder<ParkourWarriorTeamArea> {
    public ParkourWarriorExpansion(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "parkourwarrior";
    }

    @Override
    protected BaseGameInstanceManager<ParkourWarriorTeamArea> getManager() {
        return plugin.getGameManager().manager(GameModule.PARKOUR_WARRIOR);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        if (params.startsWith("area_name_")) {
            var area = resolveArea(params, "area_name_", offlinePlayer);
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : area.getGameConfig().getAreaName();
        }
        if (offlinePlayer == null || offlinePlayer.getPlayer() == null)
            return ScoreMessages.PLACEHOLDER_NONE;
        for (var metric : CheckpointMetric.values()) {
            if (!params.startsWith(metric.prefix)) continue;
            var area = resolveArea(params, metric.prefix, offlinePlayer);
            if (area == null) return ScoreMessages.PLACEHOLDER_NONE;
            return Integer.toString(
                    metric.value.applyAsInt(area.getPlayerProgress(offlinePlayer.getUniqueId())));
        }
        String prefix = "player_progress_sub_checkpoint_";
        if (!params.startsWith(prefix)) return null;
        int split = params.lastIndexOf('_');
        if (split <= prefix.length() || split == params.length() - 1)
            return ScoreMessages.PLACEHOLDER_NONE;
        var area = resolveAreaByName(params.substring(prefix.length(), split), offlinePlayer);
        if (area == null) return ScoreMessages.PLACEHOLDER_NONE;
        return Integer.toString(
                area.getPlayerProgress(offlinePlayer.getUniqueId())
                        .branch(params.substring(split + 1)));
    }

    private enum CheckpointMetric {
        MAIN("main", ParkourTally::mainSections),
        THIRD("3rd", ParkourTally::threeStar),
        FOURTH("4th", ParkourTally::fourStar),
        FIFTH("5th", ParkourTally::fiveStar),
        TOTAL_MAIN("total_main", ParkourTally::completedMain);

        final String prefix;
        final ToIntFunction<ParkourTally> value;

        CheckpointMetric(String name, ToIntFunction<ParkourTally> value) {
            prefix = "player_" + name + "_checkpoints_";
            this.value = value;
        }
    }
}
