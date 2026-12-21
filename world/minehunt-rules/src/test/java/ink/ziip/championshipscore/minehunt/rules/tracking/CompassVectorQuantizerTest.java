package ink.ziip.championshipscore.minehunt.rules.tracking;

import static ink.ziip.championshipscore.minehunt.rules.tracking.CompassVectorQuantizer.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class CompassVectorQuantizerTest {
    @Test
    void planarDistanceUsesAllFiveUpstreamBandsWithSyntheticTargets() {
        double[] starts = {0, 100, 400, 1000, 2000};
        double[] lengths = {50, 200, 500, 800, 1500};
        for (int i = 0; i < starts.length; i++) {
            var guidance = quantize(starts[i], 2048, 0, 12);
            assertEquals(Tier.values()[i], guidance.tier());
            assertEquals(lengths[i], guidance.offsetX(), 1e-9);
            assertEquals(0, guidance.offsetZ(), 1e-9);
            if (i > 0)
                assertEquals(
                        Tier.values()[i - 1], quantize(0, 0, Math.nextDown(starts[i]), 12).tier());
        }
    }

    @Test
    void quantizationConcealsHorizontalDistanceAndAngleAtEveryRange() {
        for (int x : new int[] {20, 125, 425, 1001, 2500}) {
            assertEquals(quantize(x, 0, 0, 12), quantize(x + 10, 0, .8, 12));
            var opposite = quantize(-x, 0, 0, 12);
            assertEquals(-opposite.offsetX(), quantize(x, 0, 0, 12).offsetX(), 1e-9);
        }
        assertThrows(IllegalArgumentException.class, () -> quantize(Double.NaN, 0, 0, 12));
    }

    @Test
    void verticalHintUsesStrictSymmetricThreshold() {
        assertEquals(Vertical.ABOVE, quantize(0, 12.01, 0, 12).vertical());
        assertEquals(Vertical.BELOW, quantize(0, -12.01, 0, 12).vertical());
        assertEquals(Vertical.LEVEL, quantize(0, -12, 0, 12).vertical());
        assertEquals(Vertical.LEVEL, quantize(0, 12, 0, 12).vertical());
    }

    @Test
    void departureIsOnlyUsedWhenThereIsNoLiveTargetHere() {
        assertEquals(Source.LIVE, resolve("end", "end", true));
        assertEquals(Source.PORTAL, resolve("normal", "end", true));
        assertEquals(Source.UNAVAILABLE, resolve("nether", "end", false));
    }
}
