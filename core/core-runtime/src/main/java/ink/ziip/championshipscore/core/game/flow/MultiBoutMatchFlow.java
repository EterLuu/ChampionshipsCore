package ink.ziip.championshipscore.core.game.flow;

import ink.ziip.championshipscore.core.game.session.MatchSession;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import java.util.function.*;

/**
 * Zero-based bouts. Only the terminal bout settles the match. Each countdown retires prior phase
 * work.
 */
public final class MultiBoutMatchFlow implements BoutFlow {
    private final IntPredicate matchWon;
    private final IntConsumer reset;
    private final int intervalSeconds;
    private int index;
    private boolean advancing;

    public MultiBoutMatchFlow(IntPredicate matchWon, IntConsumer reset, int intervalSeconds) {
        if (intervalSeconds < 0) throw new IllegalArgumentException("Negative countdown");
        this.matchWon = matchWon;
        this.reset = reset;
        this.intervalSeconds = intervalSeconds;
    }

    @Override
    public int index() {
        return index;
    }

    @Override
    public void finishBout(MatchSession<?> session) {
        if (advancing || session.stage() != GameStageEnum.PROGRESS || !session.current()) return;
        advancing = true;
        try {
            if (matchWon.test(index)) {
                session.settle();
                return;
            }
            session.intermission();
            reset.accept(++index);
            if (session.current() && session.stage() == GameStageEnum.STOPPING)
                session.countdownToBout(index, intervalSeconds);
        } finally {
            advancing = false;
        }
    }
}
