package ink.ziip.championshipscore.api.schedule.tgttos;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.schedule.BaseSingleGameSchedule;

public class TGTTOSScheduleManager extends BaseSingleGameSchedule {

    public TGTTOSScheduleManager(
            ChampionshipsCore championshipsCore, TGTTOSScheduleHandler handler) {
        super(championshipsCore, handler, GameTypeEnum.TGTTOS);
        handler.setScheduleManager(this);
    }
}
