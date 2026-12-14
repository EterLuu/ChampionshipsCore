package ink.ziip.championshipscore.core.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.List;

public final class PairedScheduleFixture {
    private PairedScheduleFixture() {}

    public static Object recordDrawAndWin(
            RuntimePlugin plugin,
            GameTypeEnum game,
            BasePairedGameInstance area,
            List<ChampionshipTeam> teams)
            throws Exception {
        var schedule = new PairedSchedule(plugin, allocate(ScheduleManager.class), game);
        set(area, "rightChampionshipTeam", teams.getFirst());
        set(area, "leftChampionshipTeam", teams.getLast());
        schedule.recordFinish(area);
        set(area, "matchWinner", teams.getFirst());
        schedule.recordFinish(area);
        return field(PairedSchedule.class, "standings").get(schedule);
    }
}
