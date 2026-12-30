package ink.ziip.championshipscore.minehunt.rules.replay;

import static ink.ziip.championshipscore.minehunt.rules.MineHuntWinReason.*;
import static ink.ziip.championshipscore.minehunt.rules.replay.MineHuntSettlement.Elimination.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.minehunt.rules.MineHuntRole;
import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntSettlement.Stats;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;

class MineHuntReplayEngineTest {
    private final UUID a = new UUID(0, 1),
            b = new UUID(0, 2),
            c = new UUID(0, 3),
            d = new UUID(0, 4);
    private final Set<UUID> runners = Set.of(a, b), hunters = Set.of(c, d);
    private final MineHuntReplayEngine match = new MineHuntReplayEngine(runners, hunters);

    @Test
    void disconnectTimeoutIsDistinctFromVoluntaryLeave() {
        match.disconnectTimeout(c, 60000);
        var result = match.forfeit(d, 61000).orElseThrow();
        assertEquals(HUNTERS_FORFEITED, result.reason());
        assertEquals(DISCONNECT_TIMEOUT, result.stats().get(c).elimination());
        assertEquals(FORFEIT, result.stats().get(d).elimination());
        assertEquals(
                result, MineHuntSettlement.fromAttributes(result.attributes(), runners, hunters));
    }

    @Test
    void hunterDeathsAreRepeatableAndRunnerCreditsSurviveElimination() {
        match.death(c, a, 100);
        match.death(c, a, 200);
        assertTrue(match.alive(c));
        assertTrue(match.death(a, c, 300).isEmpty());
        assertFalse(match.alive(a));
        match.death(a, d, 400);
        match.death(c, a, 500);
        var result = match.death(b, null, 600).orElseThrow();
        assertEquals(MineHuntRole.HUNTER, result.winner());
        assertEquals(RUNNERS_ELIMINATED, result.reason());
        assertEquals(2, result.stats().get(a).runnerKills());
        assertEquals(1, result.stats().get(c).hunterEliminations());
        assertEquals(c, result.stats().get(a).eliminatedBy());
        assertEquals(ENVIRONMENT, result.stats().get(b).elimination());
        assertEquals(0, result.dragonSlainMillis());
        assertTrue(match.dragonSlain(601).isEmpty());
        assertEquals(result, match.settlement().orElseThrow());
    }

    @Test
    void finalRunnerCannotHaveBeenKilledByAHunterWhoForfeited() {
        var stats =
                Map.of(
                        a, new Stats(MineHuntRole.RUNNER, 0, 0, HUNTER, c),
                        c, new Stats(MineHuntRole.HUNTER, 1, 0, FORFEIT, null),
                        d, new Stats(MineHuntRole.HUNTER, 0, 0, NONE, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> new MineHuntSettlement(MineHuntRole.HUNTER, RUNNERS_ELIMINATED, 500, stats));
    }

    @Test
    void earlierKillRemainsValidWhenHunterLeavesBeforeLastRunnerDies() {
        match.death(a, c, 100);
        match.forfeit(c, 200);
        var result = match.death(b, null, 300).orElseThrow();
        assertEquals(RUNNERS_ELIMINATED, result.reason());
        assertEquals(c, result.stats().get(a).eliminatedBy());
    }

    @Test
    void forfeitsDoNotCountAsKills() {
        assertTrue(match.forfeit(c, 200).isEmpty());
        assertTrue(match.forfeit(c, 300).isEmpty());
        assertEquals(Set.of(d), match.livingHunters());
        var result = match.forfeit(d, 400).orElseThrow();
        assertEquals(HUNTERS_FORFEITED, result.reason());
        assertEquals(MineHuntRole.RUNNER, result.winner());
        assertEquals(FORFEIT, result.stats().get(c).elimination());
        assertEquals(0, result.stats().get(b).runnerKills());
    }

    @Test
    void dragonTimePreservesMillisecondsBeyondOneDay() {
        match.forfeit(a, 1000);
        var result = match.dragonSlain(86400123L).orElseThrow();
        assertEquals(DRAGON_SLAIN, result.reason());
        assertEquals(86400123L, result.dragonSlainMillis());
        assertEquals(
                result, MineHuntSettlement.fromAttributes(result.attributes(), runners, hunters));
        assertThrows(UnsupportedOperationException.class, () -> result.stats().clear());
    }

    @Test
    void hashIndependentOfRosterIterationAndValidatedAgainstAllFields() {
        var copy =
                new MineHuntReplayEngine(
                        new LinkedHashSet<>(List.of(b, a)), new LinkedHashSet<>(List.of(d, c)));
        for (var game : List.of(match, copy)) {
            game.death(c, a, 40);
            game.death(a, d, 100);
            game.forfeit(b, 150);
        }
        var result = match.settlement().orElseThrow();
        assertEquals(result.resultHash(), copy.settlement().orElseThrow().resultHash());
        assertEquals(
                result, MineHuntSettlement.fromAttributes(result.attributes(), runners, hunters));
        for (var key : result.attributes().keySet()) {
            var bad = new HashMap<>(result.attributes());
            bad.remove(key);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> MineHuntSettlement.fromAttributes(bad, runners, hunters));
        }
        var tampered = new HashMap<>(result.attributes());
        tampered.put("elapsedMillis", "151");
        assertThrows(
                IllegalArgumentException.class,
                () -> MineHuntSettlement.fromAttributes(tampered, runners, hunters));
        assertThrows(
                IllegalArgumentException.class,
                () -> MineHuntSettlement.fromAttributes(result.attributes(), hunters, runners));
    }

    @Test
    void racingRegionsProduceExactlyOneTerminalTransition() throws Exception {
        match.forfeit(b, 1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var barrier = new CyclicBarrier(2);
            var dragon =
                    executor.submit(
                            () -> {
                                barrier.await();
                                return match.dragonSlain(500);
                            });
            var kill =
                    executor.submit(
                            () -> {
                                barrier.await();
                                return match.death(a, c, 500);
                            });
            assertNotEquals(dragon.get().isPresent(), kill.get().isPresent());
            assertEquals(match.settlement(), dragon.get().isPresent() ? dragon.get() : kill.get());
        }
    }

    @Test
    void rejectsInvalidRosterAndTimeAndDiscardsOutsiders() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new MineHuntReplayEngine(Set.of(a), Set.of(a)));
        assertThrows(IllegalArgumentException.class, () -> match.death(a, c, -1));
        assertTrue(match.death(UUID.randomUUID(), c, 0).isEmpty());
        assertEquals(runners, match.livingRunners());
    }

    @Test
    void stopPreservesAnObservedVictoryAndFencesLateObservations() {
        var won = match.dragonSlain(500);
        assertTrue(won.isPresent());
        assertEquals(won, match.stop());
        var other = new MineHuntReplayEngine(runners, hunters);
        assertTrue(other.stop().isEmpty());
        assertTrue(other.dragonSlain(501).isEmpty());
        var last = new MineHuntReplayEngine(Set.of(a), hunters);
        assertEquals(last.death(a, c, 100), last.stop());
    }
}
