package ink.ziip.championshipscore.api.schedule.frostbite;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FrostbiteScheduleManagerTest {
    @Test
    void frostbiteUsesThreeRounds() throws Exception {
        assertEquals(3, allocate(FrostbiteScheduleManager.class).getTotalRounds());
    }
}
