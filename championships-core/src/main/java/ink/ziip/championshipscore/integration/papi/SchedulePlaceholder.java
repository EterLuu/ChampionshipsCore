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
        if (params.startsWith("round_lasershowdown")) {
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.LaserShowdown));
        }
        if (params.startsWith("round_skywars")) {
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.SkyWars));
        }
        if (params.startsWith("round_tntrun")) {
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.TNTRun));
        }
        if (params.startsWith("round_tgttos")) {
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.TGTTOS));
        }
        if (params.startsWith("round_battlebox")) {
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.BattleBox));
        }
        if (params.startsWith("round_laserbox")) {
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.LaserBox));
        }
        if (params.startsWith("round_parkourtag")) {
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.ParkourTag));
        }
        if (params.startsWith("round_parkourwarrior")) {
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.ParkourWarrior));
        }
        if (params.startsWith("round_hotycodydusky")) {
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.HotyCodyDusky));
        }
        if (params.startsWith("round_riptiderush") || params.startsWith("round_raftsurvival")) {
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.RiptideRush));
        }
        if (params.equals("round_frostbite-conquest"))
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.FrostbiteConquest));
        if (params.equals("round_frostbite") || params.equals("round_frostbite-showdown"))
            return String.valueOf(scheduleManager.roundNumber(GameTypeEnum.FrostbiteFrenzy));
        if (params.startsWith("round_points")) {
            return String.valueOf(
                    plugin.getRankManager()
                            .getPointMultiple(plugin.getRankManager().getRound() + 1));
        }

        // Placeholder is unknown by the Expansion
        return null;
    }
}
