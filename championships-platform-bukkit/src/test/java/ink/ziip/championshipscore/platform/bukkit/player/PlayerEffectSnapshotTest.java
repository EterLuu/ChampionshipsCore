package ink.ziip.championshipscore.platform.bukkit.player;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class PlayerEffectSnapshotTest {
    @Test
    void finiteEffectsAgeOutAndInfiniteEffectsDoNot() {
        assertEquals(40, PlayerEffectSnapshot.remaining(60, 20));
        assertEquals(0, PlayerEffectSnapshot.remaining(60, 60));
        assertEquals(0, PlayerEffectSnapshot.remaining(60, Long.MAX_VALUE));
        assertEquals(-1, PlayerEffectSnapshot.remaining(-1, Long.MAX_VALUE));
    }
}
