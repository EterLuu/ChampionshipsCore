package ink.ziip.championshipscore.worker.session;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchState;

import org.junit.jupiter.api.Test;

import java.util.*;

class WorkerSlotDirectoryTest {
    @Test
    void registrationOrderDoesNotAffectSlotOwnershipOrLiveMatchSelection() {
        var slots = new WorkerSlotDirectory();
        var hunt = mock(WorkerMatchRegistry.class);
        var bingo = mock(WorkerMatchRegistry.class);
        var index = slots.register(GameType.MINEHUNT, hunt);
        assertSame(index, slots.register(GameType.BINGO, bingo));
        assertThrows(IllegalStateException.class, () -> slots.register(GameType.MINEHUNT, bingo));
        assertSame(hunt, slots.slot("minehunt"));
        assertSame(bingo, slots.slot("bingo"));
        assertNull(slots.slot("wrong"));
        var active = mock(WorkerMatchSession.class);
        when(hunt.activeSession()).thenReturn(active);
        when(active.state()).thenReturn(MatchState.RUNNING);
        assertEquals(List.of(hunt), slots.live());
        var other = mock(WorkerMatchSession.class);
        when(bingo.activeSession()).thenReturn(other);
        when(other.state()).thenReturn(MatchState.COUNTDOWN);
        assertEquals(Set.of(hunt, bingo), Set.copyOf(slots.live()));
        when(active.state()).thenReturn(MatchState.FINISHED);
        assertEquals(List.of(bingo), slots.live());
    }
}
