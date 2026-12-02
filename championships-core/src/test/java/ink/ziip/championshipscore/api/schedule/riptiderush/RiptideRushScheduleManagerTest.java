package ink.ziip.championshipscore.api.schedule.riptiderush;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class RiptideRushScheduleManagerTest {
    @Test
    void onlyIntermediateRoundsSkipTheSeparateResultDisplayWindow() throws Exception {

        var schedule = allocate(RiptideRushScheduleManager.class);
        assertEquals(0L, schedule.resultDisplayTicks(true));
        assertEquals(200L, schedule.resultDisplayTicks(false));
    }

    @Test
    void riptideUsesThreeRounds() throws Exception {
        assertEquals(3, allocate(RiptideRushScheduleManager.class).getTotalRounds());
    }
}
