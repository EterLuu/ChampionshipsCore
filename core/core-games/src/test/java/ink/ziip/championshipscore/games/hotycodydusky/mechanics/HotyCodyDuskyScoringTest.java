package ink.ziip.championshipscore.games.hotycodydusky.mechanics;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

class HotyCodyDuskyScoringTest {
    @Test
    void tiesAcrossArenasShareFiveDenseRanksAndSixthGetsNothing() {
        UUID a = UUID.randomUUID(),
                b = UUID.randomUUID(),
                c = UUID.randomUUID(),
                d = UUID.randomUUID(),
                e = UUID.randomUUID(),
                f = UUID.randomUUID(),
                g = UUID.randomUUID(),
                h = UUID.randomUUID();
        var awards =
                HotyCodyDuskyScoring.rankingBonuses(
                        Map.of(c, 50L, d, 40L, e, 30L, f, 20L, g, 20L, h, 10L), List.of(a, b), 60);
        assertEquals(Map.of(a, 40, b, 40, c, 30, d, 22, e, 15, f, 10, g, 10), awards);
    }

    @Test
    void theWholeInstanceHasOnlyOneRankingWhenAllPlayersHaveDied() {
        UUID a = UUID.randomUUID(),
                b = UUID.randomUUID(),
                c = UUID.randomUUID(),
                d = UUID.randomUUID();
        var deaths = Map.of(a, 40L, b, 30L, c, 30L, d, 20L);
        assertEquals(
                Map.of(a, 40, b, 30, c, 30, d, 22),
                HotyCodyDuskyScoring.rankingBonuses(deaths, List.of(), 50));
    }

    @Test
    void repeatedPassesPayEachBonusOnlyOnceAndOnlyToWaveSurvivors() {
        var passer = UUID.randomUUID();
        var escaped = UUID.randomUUID();
        var caught = UUID.randomUUID();
        var untouched = UUID.randomUUID();
        var awards =
                HotyCodyDuskyScoring.waveEscapeBonuses(
                        List.of(passer, escaped, untouched, passer),
                        Set.of(passer, escaped, caught),
                        Set.of(passer, caught),
                        12,
                        8);
        assertEquals(Map.of(passer, 20, escaped, 12), awards);
        assertThrows(UnsupportedOperationException.class, awards::clear);
    }

    @Test
    void escapeAndFrenzyBonusesCanBeDisabledIndependently() {
        var id = UUID.randomUUID();
        var players = Set.of(id);
        assertEquals(
                Map.of(id, 8),
                HotyCodyDuskyScoring.waveEscapeBonuses(players, players, players, -1, 8));
        assertEquals(
                Map.of(id, 12),
                HotyCodyDuskyScoring.waveEscapeBonuses(players, players, players, 12, 0));
    }

    @Test
    void crowdedWavePaysOnceAcrossBatchesAndRejectsStaleGenerations() {
        var awards = new HotyCodyDuskyScoring.Settlement();
        var first = new HotyCodyDuskyScoring.WaveKey(12, 1);
        var next = new HotyCodyDuskyScoring.WaveKey(13, 1);
        awards.begin(first);
        awards.record(first, 11, 0);
        awards.record(first, 8, 2);
        assertEquals(30, awards.settle(first, 15, 15).orElseThrow());
        awards.begin(first);
        assertTrue(awards.settle(first, 15, 15).isEmpty());
        awards.begin(next);
        awards.record(first, 1, 1);
        assertTrue(awards.settle(first, 12, 15).isEmpty());
        awards.record(next, 19, 0);
        assertEquals(12, awards.settle(next, 12, 15).orElseThrow());
    }
}
