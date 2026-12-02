package ink.ziip.championshipscore.api.schedule.parkourwarrior;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.schedule.BaseSingleGameSchedule;

public class ParkourWarriorScheduleManager extends BaseSingleGameSchedule {

    public ParkourWarriorScheduleManager(
            ChampionshipsCore championshipsCore, ParkourWarriorScheduleHandler handler) {
        super(championshipsCore, handler, GameTypeEnum.ParkourWarrior);
        handler.setScheduleManager(this);
    }
}
