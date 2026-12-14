package ink.ziip.championshipscore.games.frostbiteconquest.mechanics;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound;

import org.junit.jupiter.api.Test;

class ConquestSuppliesTest {
    @Test
    void cooldownKeepsProgressWhenThePhaseChanges() {
        int fast = ConquestRound.FAST;
        assertEquals(300, ConquestSupplies.nextRefresh(0));
        assertEquals(fast, ConquestSupplies.nextRefresh(fast - 300));
        assertEquals(fast + 90, ConquestSupplies.nextRefresh(fast - 150));
        assertEquals(fast + 180, ConquestSupplies.nextRefresh(fast - 1));
        assertEquals(fast + 180, ConquestSupplies.nextRefresh(fast));
    }
}
