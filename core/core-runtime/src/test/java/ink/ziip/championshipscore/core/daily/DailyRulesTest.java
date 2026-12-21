package ink.ziip.championshipscore.core.daily;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DailyRulesTest {
    @Test
    void rulesClampInvalidConfigurationToUsableCapacity() {
        DailyRules rules = new DailyRules(99, 99, 2, 3, 0);

        assertEquals(6, rules.maxPlayers());
        assertEquals(6, rules.minPlayers());
        assertEquals(3, rules.countdownSeconds());
    }
}
