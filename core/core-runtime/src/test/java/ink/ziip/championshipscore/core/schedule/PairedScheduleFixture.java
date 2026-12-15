package ink.ziip.championshipscore.core.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.session.PairedMatchSession;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.List;

public final class PairedScheduleFixture {
    private PairedScheduleFixture() {}

    public static Object recordDrawAndWin(
            RuntimePlugin plugin,
            GameTypeEnum game,
            PairedMatchSession<?> session,
            List<ChampionshipTeam> teams)
            throws Exception {
        var schedule = new PairedSchedule(plugin, allocate(ScheduleManager.class), game);
        var area = allocate(ArenaSlot.class);
        set(area, "activeSession", session);
        set(session, "slot", area);
        set(session, "teams", teams);
        schedule.recordFinish(area);
        set(session, "matchWinner", teams.getFirst());
        schedule.recordFinish(area);
        return field(PairedSchedule.class, "standings").get(schedule);
    }
}
