package ink.ziip.championshipscore.api.game.dodgebolt.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.dodgebolt.model.DodgeboltSide;

import org.junit.jupiter.api.Test;

import java.util.*;

class DodgeboltRosterTest {
    private final UUID right = UUID.randomUUID(),
            left = UUID.randomUUID(),
            reserve = UUID.randomUUID();

    @Test
    void restartRevivesOnlyAdmittedFinalists() {
        var team = new HashSet<>(Set.of(right, reserve));
        var roster = DodgeboltRoster.select(team, Set.of(left), Set.of(right, left)).orElseThrow();
        team.clear();
        assertFalse(roster.eliminated(right));
        roster.startRound();
        assertTrue(roster.eliminate(right));
        assertFalse(roster.eliminate(right));
        assertTrue(roster.eliminated(right));
        assertEquals(1, roster.eliminations());
        assertEquals(0, roster.aliveCount(DodgeboltSide.RIGHT));
        roster.startRound();
        assertEquals(1, roster.aliveCount(DodgeboltSide.RIGHT));
        assertFalse(roster.alive(reserve));
        assertFalse(roster.eliminated(reserve));
        assertEquals(0, roster.eliminations());
    }

    @Test
    void rejectsStrangersAmbiguousSidesAndOneSidedSelections() {
        assertTrue(
                DodgeboltRoster.select(Set.of(right), Set.of(left), Set.of(right, left, reserve))
                        .isEmpty());
        assertTrue(DodgeboltRoster.select(Set.of(right), Set.of(right, left), Set.of()).isEmpty());
        assertTrue(DodgeboltRoster.select(Set.of(right), Set.of(left), Set.of(left)).isEmpty());
    }
}
