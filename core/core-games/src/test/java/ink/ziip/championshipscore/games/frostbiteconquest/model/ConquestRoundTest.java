package ink.ziip.championshipscore.games.frostbiteconquest.model;

import static ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

class ConquestRoundTest {
    private static final int SEAL = 120 * 20,
            CORE = 180 * 20,
            FAST = 210 * 20,
            LIMIT = 300 * 20,
            OVERTIME = 30 * 20;
    private final List<List<UUID>> teams =
            IntStream.range(0, 16)
                    .mapToObj(i -> List.of(UUID.randomUUID(), UUID.randomUUID()))
                    .toList();

    private List<Integer> ids(int n) {
        return IntStream.rangeClosed(1, n).boxed().toList();
    }

    private ConquestRound game() {
        var r = new ConquestRound(teams, ids(teams.size()));
        teams.forEach(t -> t.forEach(id -> r.connect(id, true, 0)));
        return r;
    }

    @Test
    void contestedTeamScoreAndOvertime() {
        var r = game();
        r.capture(0, new int[] {2, 1, 1}, 20);
        r.capture(0, new int[] {0, 1}, 40);
        r.capture(0, new int[] {2, 2, 1}, 60);
        assertEquals(1, r.score(0));
        assertEquals(1, r.score(1));
        assertFalse(r.finished(LIMIT));
        assertTrue(r.overtime());
        r.capture(12, new int[] {0, 3, 1}, LIMIT + 20);
        assertEquals(5, r.score(1));
        assertTrue(r.finished(LIMIT + 20));
        r = game();
        assertFalse(r.finished(LIMIT));
        assertTrue(r.finished(LIMIT + OVERTIME));
    }

    @Test
    void sealGrantsOnePersonalImmediateReturn() {
        var r = game();
        var id = teams.getFirst().getFirst();
        r.lose(id, SEAL - 1);
        assertEquals(State.ACTIVE, r.seat(id).state());
        r.lose(id, SEAL);
        assertEquals(2, r.seat(id).returns());
        assertTrue(r.seat(id).heated(SEAL + 79));
        assertTrue(r.seat(id).canCapture(SEAL));
        r.freeze(id, SEAL + 80);
        var losses = new ArrayList<UUID>();
        r.advance(SEAL + 180, losses::add);
        assertEquals(List.of(id), losses);
        r.advance(SEAL + 181, losses::add);
        assertEquals(List.of(id), losses);
        assertEquals(State.OUT, r.seat(id).state());
        var other = teams.get(1).getFirst();
        r.freeze(other, SEAL - 100);
        r.advance(SEAL);
        assertEquals(State.ACTIVE, r.seat(other).state());
        assertEquals(1, r.seat(other).returns());
    }

    @Test
    void borderAcceleratesContinuouslyAndStopsAtTheCore() {
        assertEquals(144, borderRadius(144, SEAL));
        assertEquals(
                2 * (borderRadius(144, FAST - 20) - borderRadius(144, FAST)),
                borderRadius(144, FAST) - borderRadius(144, FAST + 20),
                1e-8);
        assertEquals(10, borderRadius(144, LIMIT + OVERTIME));
    }

    @Test
    void warmthBlocksIncomingFreezeButAllowsRescueAndExpiresAtTheDeadline() {
        var r = game();
        var id = teams.getFirst().getFirst();
        r.warm(id, 70);
        assertTrue(r.seat(id).canAct(69));
        assertFalse(r.seat(id).canCapture(69));
        r.freeze(id, 69);
        assertEquals(State.ACTIVE, r.seat(id).state());
        r.freeze(id, 70);
        assertEquals(100, r.seat(id).coldRemaining(70));
        r.rescue(id, 169);
        assertEquals(State.ACTIVE, r.seat(id).state());
        assertTrue(r.seat(id).heated(188));
        assertFalse(r.seat(id).heated(189));
    }

    @Test
    void outsideRespawnHasFourSecondsOfProtectionAndFiveMobileSecondsToReturn() {
        var r = game();
        var id = teams.getFirst().getFirst();
        var seat = r.seat(id);
        r.lose(id, SEAL);
        for (int t = SEAL; t < SEAL + 180; t++) {
            r.updateExposure(id, true, t);
            r.advance(t);
            assertTrue(seat.canAct(t));
            assertTrue(seat.canCapture(t));
            assertEquals(t >= SEAL + 80, seat.cooling());
        }
        assertEquals(1, seat.coldRemaining(SEAL + 179));
        r.advance(SEAL + 180);
        assertEquals(State.OUT, seat.state());
    }

    @Test
    void returningInsideThawingAndFreezingUseOneColdClock() {
        var r = game();
        var id = teams.getFirst().getFirst();
        var seat = r.seat(id);
        r.updateExposure(id, true, 20);
        r.updateExposure(id, false, 60);
        assertFalse(seat.cooling());
        r.updateExposure(id, true, 70);
        r.freeze(id, 90);
        r.updateExposure(id, false, 91);
        assertEquals(79, seat.coldRemaining(91));
        assertFalse(seat.canAct(91));
        assertTrue(r.rescue(id, 100));
        r.updateExposure(id, true, 119);
        r.freeze(id, 119);
        assertFalse(seat.cooling());
        assertTrue(seat.canCapture(119));
        r.updateExposure(id, true, 120);
        assertEquals(100, seat.coldRemaining(120));
        assertTrue(r.rescue(id, 121));
        assertFalse(r.rescue(id, 122));
    }

    @Test
    void allSizesAndRoundsHaveFairOpeningStationsAndStableCapacity() {
        for (int n = 2; n <= 16; n++) {
            var round = new ConquestRound(teams.subList(0, n), ids(n));
            Set<Integer> accessible = new HashSet<>();
            for (int i = 0; i < n; i++) {
                assertEquals(i, round.start(i));
                accessible.add(i / 2);
                accessible.add((i / 2 + 1) % 8);
            }
            for (int site = 0; site < 8; site++)
                assertEquals(accessible.contains(site), round.open(site, SEAL - 1));
        }
        var collision = new ConquestRound(teams.subList(0, 3), List.of(1, 17, 33));
        assertEquals(
                Set.of(0, 1, 2),
                Set.of(collision.start(0), collision.start(1), collision.start(2)));
        var r = game();
        assertTrue(r.open(12, CORE));
        assertFalse(r.open(12, CORE - 1));
        for (int i = 8; i < 12; i++) {
            assertTrue(r.open(i, CORE));
            r.capture(i, new int[] {2}, CORE);
            r.capture(i, new int[] {2}, CORE + 20);
        }
        assertEquals(4, r.score(0));
    }

    @Test
    void lastTeamFinishesInTenSecondsAndEliminatedTeamsKeepScore() {
        var r = game();
        r.capture(0, new int[] {0, 2}, 20);
        teams.subList(1, 16)
                .forEach(
                        t ->
                                t.forEach(
                                        id -> {
                                            r.lose(id, SEAL);
                                            r.lose(id, SEAL);
                                        }));
        r.advance(SEAL);
        assertFalse(r.finished(SEAL + 199));
        assertTrue(r.finished(SEAL + 200));
        assertEquals(2, r.score(1));
    }
}
