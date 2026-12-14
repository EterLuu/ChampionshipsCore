package ink.ziip.championshipscore.core.schedule.riptiderush;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.schedule.RoundSchedule;
import ink.ziip.championshipscore.core.schedule.ScheduleManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.RoundPreparer;
import ink.ziip.championshipscore.spi.game.RoundReservation;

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

    public RiptideRushScheduleManager(RuntimePlugin plugin, ScheduleManager owner) {
        super(plugin, owner, GameTypeEnum.RiptideRush);
    }
}
