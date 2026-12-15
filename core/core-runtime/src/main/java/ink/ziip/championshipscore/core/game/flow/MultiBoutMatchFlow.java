package ink.ziip.championshipscore.core.game.flow;

import ink.ziip.championshipscore.core.game.session.MatchSession;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import java.util.function.*;

/**
 * Zero-based bouts. Only the terminal bout settles the match. Each countdown retires prior phase
 * work.
 */
public final class MultiBoutMatchFlow implements BoutFlow {
    private final Predicate<MatchSession<?>> matchWon;
    private final ObjIntConsumer<MatchSession<?>> next;
    private final Consumer<MatchSession<?>> onWon;
    private int index;
    private boolean advancing;

    public MultiBoutMatchFlow(IntPredicate matchWon, IntConsumer reset, int intervalSeconds) {
        if (intervalSeconds < 0) throw new IllegalArgumentException("Negative countdown");
        this.onWon = MatchSession::settle;
        this.matchWon = session -> matchWon.test(index);
        this.next =
                (session, bout) -> {
                    session.intermission();
                    reset.accept(bout);
                    if (session.current() && session.stage() == GameStageEnum.STOPPING)
                        session.countdownToBout(bout, intervalSeconds);
                };
    }

    /** Let the session supply its own countdown or continue a course on the same clock. */
    public MultiBoutMatchFlow(Predicate<MatchSession<?>> matchWon, boolean intermission) {
        this(matchWon, intermission, MatchSession::settle);
    }

    /** A finale can hold its winning score on screen before settling. */
    public MultiBoutMatchFlow(
            Predicate<MatchSession<?>> matchWon,
            boolean intermission,
            Consumer<MatchSession<?>> onWon) {
        this.onWon = onWon;
        this.matchWon = matchWon;
        this.next =
                (session, bout) -> {
                    if (intermission) session.intermission();
                    if (session.current()
                            && session.stage()
                                    == (intermission
                                            ? GameStageEnum.STOPPING
                                            : GameStageEnum.PROGRESS)) session.prepareBout(bout);
                };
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
            if (matchWon.test(session)) {
                onWon.accept(session);
                return;
            }
            next.accept(session, ++index);
        } finally {
            advancing = false;
        }
    }
}
