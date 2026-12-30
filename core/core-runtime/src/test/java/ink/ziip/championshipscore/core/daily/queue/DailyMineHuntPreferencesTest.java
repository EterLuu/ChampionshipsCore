package ink.ziip.championshipscore.core.daily.queue;

import static ink.ziip.championshipscore.minehunt.rules.MineHuntPreference.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.daily.DailyRules;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.util.*;

class DailyMineHuntPreferencesTest {
    private final DailyQueue queue = new DailyQueue(GameTypeEnum.MineHunt);
    private final DailyRules rules = new DailyRules(2, 8, 4, 2, 5);
    private final UUID a = UUID.randomUUID(),
            b = UUID.randomUUID(),
            c = UUID.randomUUID(),
            d = UUID.randomUUID();

    private void group(UUID... members) {
        assertTrue(queue.add(members[0], Set.of(members), rules));
    }

    @Test
    void choicesCanChangeUntilDeadlineAndLateJoinersStayInQueue() {
        group(a);
        group(b);
        group(c);
        var window = new DailyMineHuntPreferences(queue.select(8), rules, 3, 15);
        group(d);
        assertFalse(window.choose(d, RUNNER));
        assertTrue(window.choose(a, HUNTER));
        assertTrue(window.choose(b, RUNNER));
        assertTrue(window.choose(b, RANDOM));
        assertEquals(RANDOM, window.preference(c));
        for (int i = 0; i < 14; i++) assertFalse(window.tick());
        assertEquals(1, window.seconds());
        assertTrue(window.teams().isEmpty());
        assertTrue(window.choose(a, RUNNER));
        assertTrue(window.tick());
        assertFalse(window.choose(b, RUNNER));
        assertFalse(window.tick());
        assertEquals(List.of(Set.of(a), Set.of(b, c)), window.teams());
        assertTrue(queue.commit(window.groups()));
        assertEquals(Set.of(d), queue.players());
    }

    @Test
    void nullChoicePreservesPreviousPreference() {
        group(a);
        group(b);
        var window = new DailyMineHuntPreferences(queue.select(8), rules, 3, 15);
        assertTrue(window.choose(a, RUNNER));
        assertFalse(window.choose(a, null));
        assertEquals(RUNNER, window.preference(a));
    }

    @Test
    void customRatioKeepsWholePartiesWhenPossible() {
        group(a, b);
        group(c);
        group(d);
        var window = new DailyMineHuntPreferences(queue.select(8), rules, 1, 1);
        window.choose(a, RUNNER);
        window.choose(c, HUNTER);
        assertTrue(window.tick());
        assertEquals(List.of(Set.of(a, b), Set.of(c, d)), window.teams());
    }

    @Test
    void partyDepartureDropsChoicesAndRequeueCannotReclaimThoseSeats() {
        group(a, b);
        group(c);
        group(d);
        var window = new DailyMineHuntPreferences(queue.select(8), rules, 3, 2);
        window.choose(a, RUNNER);
        window.choose(c, RUNNER);
        assertFalse(window.tick());
        assertEquals(Set.of(a, b), window.leave(b));
        queue.removePlayer(b);
        group(a, b);
        assertEquals(Set.of(c, d), window.players());
        assertFalse(window.choose(a, HUNTER));
        assertTrue(window.tick());
        assertEquals(List.of(Set.of(c), Set.of(d)), window.teams());
        assertTrue(queue.commit(window.groups()));
        assertEquals(Set.of(a, b), queue.players());
    }

    @Test
    void underMinimumClosesWindowAndKeepsRemainingEntries() {
        group(a, b);
        group(c);
        var window = new DailyMineHuntPreferences(queue.select(8), rules, 3, 1);
        assertTrue(window.leave(d).isEmpty());
        assertEquals(1, window.seconds());
        window.leave(a);
        queue.removePlayer(a);
        assertFalse(window.choose(c, HUNTER));
        assertFalse(window.tick());
        assertTrue(window.teams().isEmpty());
        assertEquals(Set.of(c), queue.players());
        assertEquals(queue.players(), window.players());
    }

    @Test
    void singleFullPartySplitsIntoBothFactions() {
        group(a, b, c, d);
        var window = new DailyMineHuntPreferences(queue.select(8), rules, 3, 1);
        assertTrue(window.choose(d, RUNNER));
        assertTrue(window.tick());
        assertEquals(List.of(Set.of(d), Set.of(a, b, c)), window.teams());
    }
}
