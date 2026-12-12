package ink.ziip.championshipscore.api.daily;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.acerace.runtime.AceRaceArea;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.util.*;

class DailySessionRegistryTest {
    private final DailySessionRegistry sessions = new DailySessionRegistry();
    private final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();

    private static DailySession session(AceRaceArea area, UUID... players) {
        return new DailySession(
                UUID.randomUUID(),
                GameTypeEnum.AceRace,
                "map",
                area,
                List.of(),
                Set.of(players),
                0L);
    }

    @Test
    void lateResetAndDuplicateEndCannotAffectSameMapRestart() throws Exception {
        var area = allocate(AceRaceArea.class);
        var first = session(area, a, b);
        var second = session(area, a, b);
        assertTrue(sessions.register(first));
        assertTrue(first.startSettlement());
        assertFalse(first.startSettlement());
        assertFalse(sessions.register(second));
        assertTrue(sessions.release(first));
        assertTrue(sessions.register(second));
        assertFalse(sessions.release(first));
        assertFalse(sessions.detach(first, Set.of(a, b)));
        assertSame(second, sessions.get(area));
        assertSame(second, sessions.get(a));
        assertFalse(second.settling());
        assertTrue(sessions.release(second));
        assertTrue(sessions.players().isEmpty());
    }

    @Test
    void leavingPartyDoesNotReleaseAnotherMatchOrPartiallyRegisterAnOverlap() throws Exception {
        var area = allocate(AceRaceArea.class);
        var other = allocate(AceRaceArea.class);
        var session = session(area, a, b);
        var parallel = session(other, b, c);
        assertTrue(sessions.register(session));
        assertFalse(sessions.register(parallel));
        assertNull(sessions.get(other));
        assertNull(sessions.get(c));
        assertFalse(sessions.detach(session, Set.of(a, c)));
        assertTrue(sessions.detach(session, Set.of(a, b)));
        assertTrue(session.isEmpty());
        assertSame(session, sessions.get(area));
        assertTrue(sessions.register(parallel));
        assertTrue(sessions.release(session));
        assertSame(parallel, sessions.get(b));
        assertEquals(Set.of(b, c), sessions.players());
    }

    @Test
    void gracePeriodRestartsOnReconnectAndDoesNotRelyOnQuitEvents() throws Exception {
        var session = session(allocate(AceRaceArea.class), a, b, c);
        session.disconnect(a, 0);
        session.disconnect(a, 59000);
        assertEquals(Set.of(), session.expired(Set.of(a, b), 59999));
        assertEquals(Set.of(a), session.expired(Set.of(a, b), 60000));
        session.reconnect(a);
        assertTrue(session.expired(Set.of(a, b), 60001).isEmpty());
        assertEquals(Set.of(b), session.expired(Set.of(a, b), 119999));
        assertFalse(session.abandoned(true, 120000));
        assertFalse(session.abandoned(true, 179999));
        session.reconnect(a);
        assertFalse(session.abandoned(true, 180000));
        assertFalse(session.abandoned(false, 239999));
        assertFalse(session.abandoned(true, 240000));
        assertTrue(session.abandoned(true, 300000));
    }
}
