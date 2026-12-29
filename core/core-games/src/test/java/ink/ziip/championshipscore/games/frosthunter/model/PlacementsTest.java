package ink.ziip.championshipscore.games.frosthunter.model;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.games.frosthunter.model.Placements.Placement;
import ink.ziip.championshipscore.games.frosthunter.model.Placements.Result;

import org.junit.jupiter.api.Test;

import java.util.*;

class PlacementsTest {
    private static final List<Integer> TOTALS =
            GamesConfig.defaults().frostHunter().scoring().placementTeamTotals();

    @Test
    void livingCountThenLatestWipeWithMeanAcrossOccupiedRanks() {
        var results =
                List.of(
                        new Result(1, 0, 700),
                        new Result(2, 0, 400),
                        new Result(3, 1, -1),
                        new Result(4, 4, -1),
                        new Result(5, 2, -1),
                        new Result(6, 2, -1),
                        new Result(7, 0, 700));
        assertEquals(
                List.of(
                        new Placement(4, 1, 1, 320),
                        new Placement(5, 2, 3, 254),
                        new Placement(6, 2, 3, 254),
                        new Placement(3, 4, 4, 204),
                        new Placement(1, 5, 6, 170),
                        new Placement(7, 5, 6, 170),
                        new Placement(2, 7, 7, 140)),
                Placements.rank(results, TOTALS));
    }

    @Test
    void oneSurvivorOrNoneAndMissingRanksWorthZero() {
        var wiped = List.of(new Result(10, 0, 100), new Result(11, 0, 200), new Result(12, 0, 200));
        assertEquals(
                List.of(
                        new Placement(11, 1, 2, 296),
                        new Placement(12, 1, 2, 296),
                        new Placement(10, 3, 3, 236)),
                Placements.rank(wiped, TOTALS));
        var results = new ArrayList<>(wiped);
        results.add(new Result(13, 1, -1));
        assertEquals(
                List.of(
                        new Placement(13, 1, 1, 20),
                        new Placement(11, 2, 3, 4.5),
                        new Placement(12, 2, 3, 4.5),
                        new Placement(10, 4, 4, 0)),
                Placements.rank(results, List.of(20, 9)));
        assertTrue(Placements.rank(List.of(), TOTALS).isEmpty());
    }

    @Test
    void randomizedTiesAlwaysDistributeTheEntireSixteenTeamBudget() {
        var random = new Random(6755);
        for (int trial = 0; trial < 2000; trial++) {
            var results = new ArrayList<Result>();
            for (int i = 0; i < 16; i++) {
                int living = random.nextInt(8) - 3;
                results.add(
                        living <= 0
                                ? new Result(i, 0, random.nextInt(5))
                                : new Result(i, living, -1));
            }
            var awards = Placements.rank(results, TOTALS);
            assertEquals(16, awards.size());
            assertEquals(2112, awards.stream().mapToDouble(Placement::teamTotal).sum(), 1e-9);
            Collections.shuffle(results, random);
            assertEquals(awards, Placements.rank(results, TOTALS));
            for (var award : awards)
                assertEquals(
                        TOTALS.subList(award.firstRank() - 1, award.lastRank()).stream()
                                .mapToInt(Integer::intValue)
                                .average()
                                .orElseThrow(),
                        award.teamTotal());
        }
    }
}
