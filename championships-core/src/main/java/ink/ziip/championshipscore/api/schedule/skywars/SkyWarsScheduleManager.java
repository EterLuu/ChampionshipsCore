package ink.ziip.championshipscore.api.schedule.skywars;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.schedule.BaseSingleGameSchedule;

public class SkyWarsScheduleManager extends BaseSingleGameSchedule {

    public SkyWarsScheduleManager(
            ChampionshipsCore championshipsCore, SkyWarsScheduleHandler handler) {
        super(championshipsCore, handler, GameTypeEnum.SkyWars);
        handler.setScheduleManager(this);
    }
}
