package ink.ziip.championshipscore.integration.papi;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.schedule.ScheduleManager;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

public class SchedulePlaceholder extends BasePlaceholder {
    public SchedulePlaceholder(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "schedule";
    }

    @Override
    public String onRequest(OfflinePlayer offlinePlayer, String params) {
        ScheduleManager scheduleManager = plugin.getScheduleManager();

        /* Non-Player required placeholders */

        if (params.startsWith("round_total")) {
            return String.valueOf(plugin.getRankManager().getRound());
        }
        if (params.startsWith("round_max")) {
            return String.valueOf(plugin.getRankManager().getTotalEventRounds());
        }
        if (params.startsWith("round_points")) {
            return String.valueOf(
                    plugin.getRankManager()
                            .getPointMultiple(plugin.getRankManager().getRound() + 1));
        }

        if (params.startsWith("round_")) {
            GameTypeEnum game =
                    params.equals("round_raftsurvival")
                            ? GameTypeEnum.RiptideRush
                            : GameTypeEnum.fromCommand(params.substring("round_".length()));
            if (game != null) return String.valueOf(scheduleManager.roundNumber(game));
        }
        // Placeholder is unknown by the Expansion
        return null;
    }
}
