package ink.ziip.championshipscore.api.schedule.riptiderush;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.spi.RoundPreparer;
import ink.ziip.championshipscore.api.game.spi.RoundReservation;
import ink.ziip.championshipscore.api.schedule.RoundSchedule;
import ink.ziip.championshipscore.api.schedule.ScheduleManager;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class RiptideRushScheduleManager extends RoundSchedule {

    private RoundReservation reservation;

    @Override
    protected long resultDisplayTicks(boolean hasNextRound) {
        return hasNextRound ? 0L : super.resultDisplayTicks(false);
    }

    @Override
    protected CompletionStage<Boolean> prepareNextRound() {
        var area = plugin.getGameManager().getAreaManager(gameTypeEnum).getArea(roundMap().name());
        var owner = scheduleManager.formalRound(gameTypeEnum);
        reservation =
                owner != null && area instanceof RoundPreparer preparer
                        ? preparer.prepareUpcomingEventRound(owner)
                        : null;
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

    public RiptideRushScheduleManager(CorePlugin plugin, ScheduleManager owner) {
        super(plugin, owner, GameTypeEnum.RiptideRush);
    }
}
