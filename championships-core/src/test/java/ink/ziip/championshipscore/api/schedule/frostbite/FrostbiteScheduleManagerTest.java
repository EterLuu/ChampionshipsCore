package ink.ziip.championshipscore.api.schedule.frostbite;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FrostbiteScheduleManagerTest {
    @Test
    void frostbiteUsesThreeRoundsLikeSnowballShowdown() {
        assertEquals(List.of("sample_b", "sample_a", "sample_b"),
                FrostbiteScheduleManager.roundMaps(List.of("sample_b", "sample_a")));
    }
}
