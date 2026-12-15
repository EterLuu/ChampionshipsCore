package ink.ziip.championshipscore.games.frostbiteconquest.mechanics;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.core.config.GamesConfig;

import org.junit.jupiter.api.Test;

class ConquestSuppliesTest {
    @Test
    void cooldownKeepsProgressWhenThePhaseChanges() {
        int fast = GamesConfig.defaults().frostbiteConquest().rules().fastSeconds() * 20;
        assertEquals(300, ConquestSupplies.nextRefresh(0, fast));
        assertEquals(fast, ConquestSupplies.nextRefresh(fast - 300, fast));
        assertEquals(fast + 90, ConquestSupplies.nextRefresh(fast - 150, fast));
        assertEquals(fast + 180, ConquestSupplies.nextRefresh(fast - 1, fast));
        assertEquals(fast + 180, ConquestSupplies.nextRefresh(fast, fast));
    }
}
