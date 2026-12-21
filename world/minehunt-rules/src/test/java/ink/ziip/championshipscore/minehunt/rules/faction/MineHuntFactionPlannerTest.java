package ink.ziip.championshipscore.minehunt.rules.faction;

import static ink.ziip.championshipscore.minehunt.rules.MineHuntRole.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.minehunt.rules.MineHuntPreference;
import ink.ziip.championshipscore.minehunt.rules.MineHuntRules;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

class MineHuntFactionPlannerTest {
    private final List<UUID> ids =
            IntStream.rangeClosed(1, 64).mapToObj(i -> new UUID(0, i)).toList();
    private final UUID one = ids.get(0), two = ids.get(1), three = ids.get(2), four = ids.get(3);

    @Test
    void capacityRoundsUpAtEveryRatioBoundary() {
        for (int count = 2; count <= 64; count++) {
            assertEquals((count + 3) / 4, MineHuntRules.DAILY.runners(count));
            for (int ratio : List.of(1, 2, 3, 5, Integer.MAX_VALUE)) {
                var roster = ids.subList(0, count);
                var planned =
                        MineHuntFactionPlanner.plan(
                                roster, Map.of(), List.of(), ratio, new Random(137));
                assertEquals(roster, List.copyOf(planned.keySet()));
                assertEquals(
                        (long) Math.ceil(count / (1.0 + ratio)),
                        Collections.frequency(planned.values(), RUNNER));
                assertTrue(planned.containsValue(HUNTER));
            }
        }
    }

    @Test
    void solvesPartyPackingBeforeIndividualPreferences() {
        // A complete two-player party fits and there is room for both three-player parties as
        // hunters.
        var parties =
                List.of(
                        Set.copyOf(ids.subList(0, 3)),
                        Set.copyOf(ids.subList(3, 6)),
                        Set.copyOf(ids.subList(6, 8)));
        var roles =
                MineHuntFactionPlanner.plan(
                        ids.subList(0, 8),
                        Map.of(one, MineHuntPreference.RUNNER),
                        parties,
                        3,
                        new Random(2));
        assertEquals(2, Collections.frequency(roles.values(), RUNNER));
        for (int i = 0; i < 8; i++) assertEquals(i < 6 ? HUNTER : RUNNER, roles.get(ids.get(i)));
    }

    @Test
    void oversizedPartySplitsOnlyAtCapacityAndHonorsPreferences() {
        var roster = ids.subList(0, 8);
        var prefs =
                Map.of(
                        one,
                        MineHuntPreference.HUNTER,
                        two,
                        MineHuntPreference.RUNNER,
                        three,
                        MineHuntPreference.RUNNER,
                        four,
                        MineHuntPreference.RANDOM);
        var planned =
                MineHuntFactionPlanner.plan(
                        roster, prefs, List.of(Set.copyOf(roster)), 3, new Random(2));
        assertEquals(RUNNER, planned.get(two));
        assertEquals(RUNNER, planned.get(three));
        assertEquals(HUNTER, planned.get(one));
        assertEquals(HUNTER, planned.get(four));
        assertThrows(UnsupportedOperationException.class, () -> planned.put(one, RUNNER));
    }

    @Test
    void explicitPreferencesBeatNeutralChoicesAndSeedBreaksTiesDeterministically() {
        var roster = ids.subList(0, 4);
        var preferences =
                Map.of(
                        one,
                        MineHuntPreference.HUNTER,
                        two,
                        MineHuntPreference.RUNNER,
                        three,
                        MineHuntPreference.RANDOM);
        for (int seed = 0; seed < 32; seed++) {
            var result =
                    MineHuntFactionPlanner.plan(
                            roster, preferences, List.of(), 3, new Random(seed));
            assertEquals(RUNNER, result.get(two));
            var tied =
                    MineHuntFactionPlanner.plan(roster, Map.of(), List.of(), 3, new Random(seed));
            assertEquals(
                    tied,
                    MineHuntFactionPlanner.plan(roster, Map.of(), List.of(), 3, new Random(seed)));
        }
    }

    @Test
    void rejectsBadRatiosDuplicatedMembersAndOverlappingParties() {
        assertThrows(
                IllegalArgumentException.class, () -> MineHuntFactionPlanner.runnerCount(1, 3));
        assertThrows(
                IllegalArgumentException.class, () -> MineHuntFactionPlanner.runnerCount(3, 0));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        MineHuntFactionPlanner.plan(
                                List.of(one, one), Map.of(), List.of(), 3, new Random()));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        MineHuntFactionPlanner.plan(
                                ids,
                                Map.of(),
                                List.of(Set.of(one, two), Set.of(two, three)),
                                3,
                                new Random()));
    }
}
