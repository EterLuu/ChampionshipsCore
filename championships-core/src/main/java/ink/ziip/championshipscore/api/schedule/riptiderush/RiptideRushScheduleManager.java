package ink.ziip.championshipscore.api.schedule.riptiderush;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.riptiderush.runtime.RiptideRushArea;
import ink.ziip.championshipscore.api.schedule.RoundSchedule;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class RiptideRushScheduleManager extends RoundSchedule {

    private RiptideRushArea upcomingArea;

    @Override
    protected long resultDisplayTicks(boolean hasNextRound) {
        return hasNextRound ? 0L : super.resultDisplayTicks(false);
    }

    @Override
    protected CompletionStage<Boolean> prepareNextRound() {
        upcomingArea = plugin.getGameManager().manager(GameModule.RIPTIDE_RUSH).getArea(getArea());
        return upcomingArea == null
                ? CompletableFuture.completedFuture(false)
                : upcomingArea.prepareUpcomingEventRound();
    }

    @Override
    public void endSchedule() {
        RiptideRushArea pending = upcomingArea;
        upcomingArea = null;
        super.endSchedule();
        if (pending != null) pending.cancelUpcomingEventRound();
    }

    public RiptideRushScheduleManager(ChampionshipsCore plugin) {
        super(plugin, GameTypeEnum.RiptideRush);
    }
}
