package ink.ziip.championshipscore.api.schedule.riptiderush;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.riptiderush.runtime.RiptideRushArea;
import ink.ziip.championshipscore.api.schedule.RoundSchedule;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class RiptideRushScheduleManager extends RoundSchedule {

    private RiptideRushArea.CourseReservation reservation;

    @Override
    protected long resultDisplayTicks(boolean hasNextRound) {
        return hasNextRound ? 0L : super.resultDisplayTicks(false);
    }

    @Override
    protected CompletionStage<Boolean> prepareNextRound() {
        var area =
                plugin.getGameManager().manager(GameModule.RIPTIDE_RUSH).getArea(roundMap().name());
        var owner = scheduleManager.formalRound(gameTypeEnum);
        reservation = area == null || owner == null ? null : area.prepareUpcomingEventRound(owner);
        return reservation == null
                ? CompletableFuture.completedFuture(false)
                : reservation.readiness();
    }

    @Override
    public void endSchedule() {
        var pending = reservation;
        reservation = null;
        try {
            super.endSchedule();
        } finally {
            if (pending != null) pending.close();
        }
    }

    public RiptideRushScheduleManager(ChampionshipsCore plugin) {
        super(plugin, GameTypeEnum.RiptideRush);
    }
}
