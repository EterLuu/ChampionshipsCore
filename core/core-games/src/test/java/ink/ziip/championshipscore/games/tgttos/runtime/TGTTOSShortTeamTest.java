package ink.ziip.championshipscore.games.tgttos.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.GamesConfig;

import org.junit.jupiter.api.Test;

class TGTTOSShortTeamTest {
    @Test
    void bonusOnlyOnLastRegisteredArrival() {
        var rules = GamesConfig.defaults().tgttos().scoring();
        for (int members = 1; members <= 4; members++) {
            for (int arrived = 0; arrived <= members + 1; arrived++) {
                assertEquals(
                        Math.max(0, members - arrived), TGTTOSSession.remaining(members, arrived));
                for (int place = 0; place < 4; place++)
                    assertEquals(
                            arrived == members && place < 3 ? 24 - 6 * place : 0,
                            TGTTOSSession.teamBonus(rules, members, arrived, place));
            }
        }
    }
}
