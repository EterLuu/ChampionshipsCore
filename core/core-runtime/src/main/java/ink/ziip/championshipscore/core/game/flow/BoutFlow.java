package ink.ziip.championshipscore.core.game.flow;

import ink.ziip.championshipscore.core.game.session.MatchSession;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

/** Session-owned controller. Preparation follows the optional shared introduction. */
public interface BoutFlow {
    default void prepare(MatchSession<?> session) {
        if (session.stage() == GameStageEnum.PREPARATION) session.prepareBout(index());
    }

    default int index() {
        return 0;
    }

    void finishBout(MatchSession<?> session);
}
