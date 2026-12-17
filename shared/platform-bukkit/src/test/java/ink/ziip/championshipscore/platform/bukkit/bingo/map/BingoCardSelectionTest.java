package ink.ziip.championshipscore.platform.bukkit.bingo.map;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class BingoCardSelectionTest {
    @Test
    void independentSpectatorsCycleThroughTeamsAndAggregate() {
        var selection = new BingoCardSelection<>(List.of(5, 3));
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        assertNull(selection.team(a));
        selection.next(a);
        assertEquals(5, selection.team(a));
        assertNull(selection.team(b));
        selection.next(b);
        selection.next(a);
        assertEquals(3, selection.team(a));
        selection.next(a);
        assertNull(selection.team(a));
        assertEquals(5, selection.team(b));
        selection.reset(b);
        assertNull(selection.team(b));
    }
}
