package ink.ziip.championshipscore.core.daily.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.core.daily.DailyRules;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

class DailyQueueTest {
    private final DailyRules rules = new DailyRules(2, 8, 4, 2, 5);

    @Test
    void leavingAndRejoiningInvalidatesOldSelection() {
        DailyQueue queue = new DailyQueue(GameTypeEnum.Bingo);
        UUID group = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        assertTrue(queue.add(group, Set.of(first, second), rules));

        var selected = queue.select(2);
        assertEquals(Set.of(first, second), queue.removePlayer(first));
        assertEquals(0, queue.size());
        assertTrue(queue.add(group, Set.of(first, second), rules));
        assertFalse(queue.commit(selected));
        assertEquals(2, queue.size());
    }

    @Test
    void rejectsPartyLargerThanOneTeam() {
        DailyQueue queue = new DailyQueue(GameTypeEnum.AceRace);
        Set<UUID> players =
                Set.of(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID());

        assertFalse(queue.canAdd(players, rules));
    }

    @Test
    void keepsOverflowQueuedForAnotherRuntimeInstance() {
        DailyQueue queue = new DailyQueue(GameTypeEnum.AceRace);
        for (int index = 0; index < 4; index++) {
            UUID player = UUID.randomUUID();
            assertTrue(queue.add(player, Set.of(player), rules));
        }

        List<DailyQueue.Group> firstMatch = queue.select(2);
        assertEquals(firstMatch, queue.select(2));
        assertTrue(queue.commit(firstMatch));
        List<DailyQueue.Group> secondMatch = queue.select(2);
        assertTrue(queue.commit(secondMatch));

        assertEquals(2, firstMatch.size());
        assertEquals(2, secondMatch.size());
        assertEquals(0, queue.size());
    }

    @Test
    void addingPlayerDoesNotResetActiveCountdown() {
        DailyQueue queue = new DailyQueue(GameTypeEnum.AceRace);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        assertTrue(queue.add(first, Set.of(first), rules));

        queue.countdown(3);
        assertTrue(queue.add(second, Set.of(second), rules));

        assertEquals(3, queue.countdown());
    }

    @Test
    void skipsOnlyWhenNeededToFillExactSeatCount() {
        var queue = new DailyQueue(GameTypeEnum.AceRace);
        var exact = new DailyRules(6, 6, 4, 2, 5);
        for (int size : List.of(2, 3, 4)) {
            var members = new java.util.HashSet<UUID>();
            while (members.size() < size) members.add(UUID.randomUUID());
            assertTrue(queue.add(UUID.randomUUID(), members, exact));
        }
        assertTrue(queue.ready(exact));
        var seats = queue.select(exact);
        assertEquals(List.of(2, 4), seats.stream().map(g -> g.players().size()).toList());
        assertEquals(2, DailyTeamAllocator.allocate(seats, exact).size());
        assertTrue(queue.commit(seats));
        assertEquals(3, queue.size());
        assertFalse(queue.ready(exact));
    }
}
