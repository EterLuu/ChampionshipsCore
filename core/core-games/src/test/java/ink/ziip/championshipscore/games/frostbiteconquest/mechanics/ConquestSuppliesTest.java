package ink.ziip.championshipscore.games.frostbiteconquest.mechanics;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestSupply;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

class ConquestSuppliesTest {
    @Test
    void regularAndTacticalCooldownsScaleProportionallyAcrossOverdriveBoundary() {
        int fast = GamesConfig.defaults().frostbiteConquest().rules().fastSeconds() * 20;
        assertEquals(360, ConquestSupplies.nextRefresh(0, fast));
        assertEquals(fast, ConquestSupplies.nextRefresh(fast - 360, fast));
        assertEquals(fast + 100, ConquestSupplies.nextRefresh(fast - 180, fast));
        assertEquals(fast + 200, ConquestSupplies.nextRefresh(fast - 1, fast));
        assertEquals(fast + 200, ConquestSupplies.nextRefresh(fast, fast));

        assertEquals(
                600,
                ConquestSupplies.nextRefresh(
                        0,
                        fast,
                        ConquestSupplies.TACTICAL_NORMAL_COOLDOWN,
                        ConquestSupplies.TACTICAL_FAST_COOLDOWN));
        assertEquals(
                fast + 160,
                ConquestSupplies.nextRefresh(
                        fast - 300,
                        fast,
                        ConquestSupplies.TACTICAL_NORMAL_COOLDOWN,
                        ConquestSupplies.TACTICAL_FAST_COOLDOWN));
        assertEquals(
                fast + 320,
                ConquestSupplies.nextRefresh(
                        fast,
                        fast,
                        ConquestSupplies.TACTICAL_NORMAL_COOLDOWN,
                        ConquestSupplies.TACTICAL_FAST_COOLDOWN));
    }

    @Test
    void replacementNeverOverwritesOppositeSlotWhenNoAlternativeExistsInHeldSlot() {
        List<ConquestSupply> tacticalPool =
                Arrays.stream(ConquestSupply.values())
                        .filter(s -> s.collectible && s.tactical)
                        .toList();

        // Holding ICE_PICK in slot 0 and EMBER in slot 1, selecting slot 0 and sneaking on a
        // tactical crate must NOT overwrite slot 1 because ICE_PICK is the only slot-0 tactical
        // item.
        assertTrue(
                ConquestSupplies.eligiblePoolForSlots(
                                tacticalPool,
                                ConquestSupply.ICE_PICK,
                                ConquestSupply.EMBER,
                                0,
                                true)
                        .isEmpty());

        // Selecting slot 1 while sneaking offers SPAWNFIRE (same slot 1, different item).
        assertEquals(
                List.of(ConquestSupply.SPAWNFIRE),
                ConquestSupplies.eligiblePoolForSlots(
                        tacticalPool, ConquestSupply.ICE_PICK, ConquestSupply.EMBER, 1, true));
    }
}
