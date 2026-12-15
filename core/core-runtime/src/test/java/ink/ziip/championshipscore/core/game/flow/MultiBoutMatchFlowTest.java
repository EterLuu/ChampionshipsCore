package ink.ziip.championshipscore.core.game.flow;

import static ink.ziip.championshipscore.spi.game.GameStageEnum.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.game.session.MatchSession;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

class MultiBoutMatchFlowTest {
    @Test
    void courseChangesStageWithoutStoppingTheClockAndRejectsStaleTicks() {
        var session = mock(MatchSession.class);
        when(session.current()).thenReturn(true);
        when(session.stage()).thenReturn(PROGRESS);
        var won = new AtomicBoolean();
        var flow = new MultiBoutMatchFlow(s -> won.get(), false);
        doAnswer(
                        call -> {
                            flow.finishBout(session);
                            return null;
                        })
                .when(session)
                .prepareBout(1);
        flow.finishBout(session);
        verify(session).prepareBout(1);
        verify(session, never()).intermission();
        assertEquals(1, flow.index());
        won.set(true);
        flow.finishBout(session);
        verify(session).settle();
        when(session.current()).thenReturn(false);
        flow.finishBout(session);
        verify(session, times(1)).settle();
        assertEquals(1, flow.index());
    }

    @Test
    void finaleRestartsWithItsOwnCountdownAndCanDelaySettlement() {
        var session = mock(MatchSession.class);
        when(session.current()).thenReturn(true);
        when(session.stage()).thenReturn(PROGRESS, STOPPING, PROGRESS);
        var won = new AtomicBoolean();
        var displayed = new AtomicBoolean();
        var flow = new MultiBoutMatchFlow(s -> won.get(), true, s -> displayed.set(true));
        flow.finishBout(session);
        var calls = inOrder(session);
        calls.verify(session).intermission();
        calls.verify(session).prepareBout(1);
        assertFalse(displayed.get());
        won.set(true);
        flow.finishBout(session);
        assertTrue(displayed.get());
        assertEquals(1, flow.index());
        verify(session, never()).settle();
    }
}
