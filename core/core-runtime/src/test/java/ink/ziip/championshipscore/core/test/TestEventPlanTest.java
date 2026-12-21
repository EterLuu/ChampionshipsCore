package ink.ziip.championshipscore.core.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;

import org.junit.jupiter.api.Test;

import java.util.List;

class TestEventPlanTest {
    @Test
    void freezesRoundOrderAndNormalizesGameCommand() {
        TestEventPlan plan =
                new TestEventPlan("Smoke", List.of(new TestEventPlan.Round("TNTRun", "astra")));

        assertEquals("Smoke", plan.profile());
        assertEquals("tntrun", plan.rounds().getFirst().game());
        assertEquals("astra", plan.rounds().getFirst().map());
        assertThrows(UnsupportedOperationException.class, () -> plan.rounds().clear());
    }

    @Test
    void rejectsUnknownGamesAndEmptyPlans() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new TestEventPlan("x", List.of(new TestEventPlan.Round("unknown", null))));
        assertThrows(IllegalArgumentException.class, () -> new TestEventPlan("x", List.of()));
    }

    @Test
    void eachRoundFreezesItsOwnVariantAndRoundsWithoutOneUseFixedPoints() {
        var variant =
                new BingoVariantRules(
                        BingoMode.POINTS, BingoDifficulty.EXTREME, 1, BingoRemix.ETERNAL_NIGHT);
        TestEventPlan plan =
                new TestEventPlan(
                        "Smoke",
                        List.of(
                                new TestEventPlan.Round("bingo", "bingo", variant),
                                new TestEventPlan.Round("tntrun", "astra")));
        assertEquals(variant, plan.rounds().getFirst().variant());
        assertEquals(BingoVariantRules.FIXED_POINTS, plan.rounds().get(1).variant());
    }
}
