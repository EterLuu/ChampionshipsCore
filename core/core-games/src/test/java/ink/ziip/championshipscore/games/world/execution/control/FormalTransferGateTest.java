package ink.ziip.championshipscore.games.world.execution.control;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.world.execution.control.FormalTransferGate.Limits;
import ink.ziip.championshipscore.games.world.execution.control.FormalTransferGate.Verdict;

import org.junit.jupiter.api.Test;

import java.util.*;

class FormalTransferGateTest {
    private static final Limits LIMITS = new Limits(8, 35_000, 3, 45_000, 240_000, 0.9);
    private static final int TEAM_SIZE = 4;

    private long now = 1_000;

    private static UUID id(int player) {
        return new UUID(0, player);
    }

    private static Set<UUID> ids(int from, int to) {
        var result = new LinkedHashSet<UUID>();
        for (int i = from; i < to; i++) result.add(id(i));
        return result;
    }

    private static Map<UUID, Integer> roster(int players) {
        var result = new LinkedHashMap<UUID, Integer>();
        for (int i = 0; i < players; i++) result.put(id(i), i / TEAM_SIZE);
        return result;
    }

    private FormalTransferGate gate(int players) {
        return new FormalTransferGate(roster(players), Set.of(), LIMITS, now);
    }

    private static int team(UUID id) {
        return (int) id.getLeastSignificantBits() / TEAM_SIZE;
    }

    @Test
    void sixtyFourPlayersTravelInWholeSquadsWithAtMostEightInFlight() {
        var gate = gate(64);
        var inFlight = new LinkedHashSet<UUID>();
        var routed = new ArrayList<UUID>();
        Verdict verdict = Verdict.WAIT;
        while (verdict == Verdict.WAIT) {
            var step = gate.tick(now, ignored -> true);
            inFlight.addAll(step.route());
            routed.addAll(step.route());
            assertTrue(inFlight.size() <= 8, "in flight " + inFlight.size());
            var squads = new HashMap<Integer, Integer>();
            step.route().forEach(id -> squads.merge(team(id), 1, Integer::sum));
            assertTrue(squads.values().stream().allMatch(size -> size == TEAM_SIZE), "" + squads);
            verdict = step.verdict();
            // About 0.75 logins a second, as observed on the live Worker.
            now += 1_333;
            var next = inFlight.stream().findFirst();
            next.ifPresent(
                    id -> {
                        inFlight.remove(id);
                        gate.arrived(id, now);
                    });
        }
        assertEquals(Verdict.START, verdict);
        assertEquals(List.copyOf(ids(0, 64)), routed);
        assertFalse(gate.active());
        assertTrue(gate.missing().isEmpty());
    }

    @Test
    void aTimedOutAttemptIsRequeuedAndAttemptsStopAtThree() {
        var gate =
                new FormalTransferGate(
                        roster(1), Set.of(), new Limits(8, 35_000, 3, 900_000, 900_000, 0.9), now);
        for (int attempt = 0; attempt < 3; attempt++) {
            assertEquals(List.of(id(0)), gate.tick(now, ignored -> true).route());
            now += 34_999;
            assertTrue(gate.tick(now, ignored -> true).route().isEmpty());
            now += 1;
            // Expiry only requeues. The backoff separates it from the next proxy request.
            assertTrue(gate.tick(now, ignored -> true).route().isEmpty());
            now += 5_000;
        }
        var step = gate.tick(now, ignored -> true);
        assertTrue(step.route().isEmpty());
        assertEquals(Verdict.ABORT, step.verdict());
        assertFalse(gate.active());
    }

    @Test
    void anArrivalDuringTheRetryDelayPreventsAnotherDispatch() {
        var gate = gate(1);
        gate.tick(now, ignored -> true);
        now += 35_000;
        assertEquals(Verdict.WAIT, gate.tick(now, ignored -> true).verdict());
        gate.arrived(id(0), now);
        now += 5_000;
        var step = gate.tick(now, ignored -> true);
        assertTrue(step.route().isEmpty());
        assertEquals(Verdict.START, step.verdict());
    }

    /** Deliver the given arrivals, then let the pass stall. */
    private Verdict stalledWith(FormalTransferGate gate, Set<UUID> arrived, Set<UUID> online) {
        gate.tick(now, online::contains);
        arrived.forEach(id -> gate.arrived(id, now));
        now += 44_999;
        assertEquals(Verdict.WAIT, gate.tick(now, online::contains).verdict());
        now += 1;
        return gate.tick(now, online::contains).verdict();
    }

    @Test
    void aMassDisconnectStillCountsAsMissingInsteadOfAFullLobby() {
        assertEquals(Verdict.ABORT, stalledWith(gate(64), ids(0, 21), Set.of()));
    }

    @Test
    void fiftyEightOfSixtyFourStartsShortOnlyWithEveryTeamRepresented() {
        // One player missing from each of six squads.
        var spread = ids(0, 64);
        for (int team = 0; team < 6; team++) spread.remove(id(team * TEAM_SIZE));
        assertEquals(58, spread.size());
        assertEquals(Verdict.START_SHORT, stalledWith(gate(64), spread, ids(0, 64)));

        now = 1_000;
        spread.remove(id(6 * TEAM_SIZE));
        assertEquals(Verdict.ABORT, stalledWith(gate(64), spread, ids(0, 64)));

        // Sixty arrivals are plenty, but one squad is absent entirely.
        now = 1_000;
        assertEquals(Verdict.ABORT, stalledWith(gate(64), ids(0, 60), ids(0, 64)));
    }

    @Test
    void anExactNinetyPercentShareIsEnough() {
        var arrived = ids(0, 10);
        arrived.remove(id(0));
        assertEquals(Verdict.START_SHORT, stalledWith(gate(10), arrived, ids(0, 10)));
    }

    @Test
    void theHardLimitEndsAPassThatStillTricklesIn() {
        var gate = gate(64);
        long opened = now;
        for (int i = 0; now - opened < 240_000; i++) {
            assertEquals(Verdict.WAIT, gate.tick(now, ignored -> true).verdict());
            now += 30_000;
            gate.arrived(id(i), now);
        }
        assertEquals(Verdict.ABORT, gate.tick(now, ignored -> true).verdict());
    }

    @Test
    void aDroppedPlayerMayReturnBeforeTheStallLimitAndIsRoutedAgain() {
        var gate = gate(2);
        gate.tick(now, ignored -> true);
        gate.arrived(id(0), now);
        now += 35_000;
        var gone = gate.tick(now, ignored -> false);
        assertEquals(Verdict.WAIT, gone.verdict());
        assertFalse(gate.active());
        assertEquals(List.of(id(1)), gate.missing());
        assertTrue(gate.tick(now, ignored -> true).route().isEmpty());
        now += 5_000;
        assertEquals(List.of(id(1)), gate.tick(now, ignored -> true).route());
    }

    @Test
    void lateSeatsKeepTheirRemainingAttemptsAfterAShortStart() {
        var gate = gate(10);
        var arrived = ids(0, 10);
        arrived.remove(id(9));
        gate.tick(now, ignored -> true);
        now += 1;
        gate.tick(now, ignored -> true);
        arrived.forEach(id -> gate.arrived(id, now));
        gate.tick(now, ignored -> true);
        now += 45_000;
        assertEquals(Verdict.START_SHORT, gate.tick(now, ignored -> true).verdict());
        assertTrue(gate.active());
        int retries = 0;
        for (int i = 0; i < 100 && gate.active(); i++) {
            retries += gate.tick(now, ignored -> true).route().size();
            now += 5_000;
        }
        assertEquals(2, retries);
        assertFalse(gate.active());
    }

    @Test
    void retainedPlayersCountAsPresentAndAreNeverRouted() {
        assertEquals(
                Verdict.START,
                new FormalTransferGate(roster(4), ids(0, 4), LIMITS, now)
                        .tick(now, ignored -> true)
                        .verdict());
        var gate = new FormalTransferGate(roster(64), ids(0, 63), LIMITS, now);
        assertEquals(List.of(id(63)), gate.tick(now, ignored -> true).route());
        now += 45_000;
        assertEquals(Verdict.START_SHORT, gate.tick(now, ignored -> true).verdict());
    }

    @Test
    void reconnectsAreRequeuedUntilTheAttemptsRunOut() {
        var gate = gate(1);
        assertFalse(gate.reconnected(id(7), now));
        for (int attempt = 0; attempt < 3; attempt++) {
            assertTrue(gate.reconnected(id(0), now));
            assertTrue(gate.tick(now, ignored -> true).route().isEmpty());
            now += 5_000;
            assertEquals(List.of(id(0)), gate.tick(now, ignored -> true).route());
        }
        // The ordinary reconnect path takes over from here, and after an arrival.
        assertFalse(gate.reconnected(id(0), now));
        gate.arrived(id(0), now);
        assertFalse(gate.reconnected(id(0), now));
    }

    @Test
    void withdrawnSeatsAreNoLongerExpectedAndAnEmptyPassStarts() {
        var gate = gate(2);
        gate.tick(now, ignored -> true);
        gate.arrived(id(0), now);
        gate.withdrawn(List.of(id(1)));
        assertEquals(Verdict.START, gate.tick(now, ignored -> true).verdict());
        assertEquals(Verdict.START, gate(0).tick(now, ignored -> true).verdict());
    }

    @Test
    void aSquadLargerThanTheWindowIsSplitInsteadOfWaitingForever() {
        var expected = new LinkedHashMap<UUID, Integer>();
        ids(0, 10).forEach(id -> expected.put(id, 1));
        var gate = new FormalTransferGate(expected, Set.of(), LIMITS, now);
        assertEquals(List.copyOf(ids(0, 8)), gate.tick(now, ignored -> true).route());
        ids(0, 8).forEach(id -> gate.arrived(id, now));
        assertEquals(List.copyOf(ids(8, 10)), gate.tick(now, ignored -> true).route());
    }
}
