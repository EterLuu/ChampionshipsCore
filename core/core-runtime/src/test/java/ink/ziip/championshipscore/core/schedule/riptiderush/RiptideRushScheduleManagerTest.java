package ink.ziip.championshipscore.core.schedule.riptiderush;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class RiptideRushScheduleManagerTest {
    @Test
    void allRoundsDisplayResultsForTenSeconds() throws Exception {

        var schedule = allocate(RiptideRushScheduleManager.class);
        assertEquals(200L, schedule.resultDisplayTicks(true));
        assertEquals(200L, schedule.resultDisplayTicks(false));
    }
}
