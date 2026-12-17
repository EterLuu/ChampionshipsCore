package ink.ziip.championshipscore.core.game.instance;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class RunScoresTest {
    @Test
    void weightedDisplayKeepsRawAmountsAndLiteralReason() {
        assertEquals("+15 积分", plain(SlotLifecycle.scorePill(15, 1, false, null)));
        assertEquals(
                "+18 团队积分 (12×1.5x) · <danger>%reason%",
                plain(SlotLifecycle.scorePill(12, 1.5, true, "<danger>%reason%")));
        assertEquals("-4 积分", plain(SlotLifecycle.scorePill(-4, 1, false, " ")));
    }

    private static String plain(net.kyori.adventure.text.Component line) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(line);
    }

    @Test
    void formalRecipientsIncludeStartersAndLateArrivalsButNotAbsentOrUnregisteredPlayers() {
        var scores = new RunScores();
        UUID early = UUID.randomUUID(),
                late = UUID.randomUUID(),
                offline = UUID.randomUUID(),
                guest = UUID.randomUUID(),
                scored = UUID.randomUUID();
        var roster = List.of(early, late, offline, guest);
        scores.recordStarters(roster, early::equals);
        assertTrue(scores.award(scored, 5));
        var online = Set.of(late, guest);
        var registered = Set.of(early, late, offline);
        assertEquals(
                Set.of(early, late, scored),
                scores.recipients(true, roster, online::contains, registered::contains));
        assertEquals(
                Set.of(scored),
                scores.recipients(false, roster, online::contains, registered::contains));
    }

    @Test
    void lateAwardsCannotChangePublishedResultsOrTheNextAdmission() {
        var scores = new RunScores();
        var id = UUID.randomUUID();
        scores.award(id, 7.5);
        scores.seal();
        assertFalse(scores.award(id, 8));
        assertEquals(Map.of(id, 7.5), scores.snapshot());
        assertThrows(UnsupportedOperationException.class, () -> scores.snapshot().clear());
        var next = new RunScores();
        assertTrue(next.award(id, 1));
        assertEquals(Map.of(id, 1D), next.snapshot());
    }
}
