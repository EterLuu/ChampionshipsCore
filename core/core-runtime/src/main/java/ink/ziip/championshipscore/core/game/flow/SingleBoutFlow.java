package ink.ziip.championshipscore.core.game.flow;

import ink.ziip.championshipscore.core.game.session.MatchSession;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

public class SingleBoutFlow implements BoutFlow {
    @Override
    public void finishBout(MatchSession<?> session) {
        if (session.stage() == GameStageEnum.PROGRESS) session.settle();
    }
}
