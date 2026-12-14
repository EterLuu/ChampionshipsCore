package ink.ziip.championshipscore.core.game.instance.multiteam;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class RaceCompletionTest {
    @Test
    void onlyCurrentRequiredParticipantsCountAndThereMustBeAtLeastOne() {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var departed = UUID.randomUUID();
        var roster = List.of(first, second);
        var finished = Set.of(first, departed);
        assertFalse(RaceCompletion.allFinished(roster, ignored -> true, finished::contains));
        assertTrue(RaceCompletion.allFinished(roster, first::equals, finished::contains));
        assertTrue(
                RaceCompletion.allFinished(
                        List.of(first, first), ignored -> true, finished::contains));
        assertTrue(RaceCompletion.allFinished(roster, ignored -> true, roster::contains));
        assertFalse(RaceCompletion.allFinished(roster, ignored -> false, finished::contains));
        assertFalse(RaceCompletion.allFinished(List.of(), ignored -> true, finished::contains));
    }
}
