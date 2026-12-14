package ink.ziip.championshipscore.api.game.riptiderush.runtime;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class RiptideNoticesTest {
    @Test
    void shieldExpiresOnceAndResetEndsItImmediately() {
        var notices = new RiptideNotices();
        notices.expireTeamShields();
        for (int i = 0; i < 40; i++) {
            assertTrue(notices.teamShieldNotice());
            notices.advance();
        }
        assertFalse(notices.teamShieldNotice());
        notices.expireTeamShields();
        notices.reset();
        assertEquals(0, notices.ticks());
        assertFalse(notices.teamShieldNotice());
        assertFalse(notices.hasQuestion());
    }
}
