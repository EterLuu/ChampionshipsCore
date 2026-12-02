package ink.ziip.championshipscore.api.schedule.iamnotarobot;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.schedule.BaseSingleGameSchedule;

public final class RobotScheduleManager extends BaseSingleGameSchedule {
    public RobotScheduleManager(ChampionshipsCore plugin, RobotScheduleHandler handler) {
        super(plugin, handler, GameTypeEnum.IAmNotARobot);
        handler.setScheduleManager(this);
    }
}
