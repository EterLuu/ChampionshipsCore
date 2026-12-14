package ink.ziip.championshipscore.core.daily;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class WebLeaderboardSnapshotTest {
    @Test
    void newDailyGameCannotBreakAnOlderWebCatalog() {
        CCConfig.WEB_LEADERBOARD_SYNC_ENABLED_GAMES = null;
        for (GameTypeEnum game :
                List.of(
                        GameTypeEnum.Bingo,
                        GameTypeEnum.AceRace,
                        GameTypeEnum.DragonEggCarnival,
                        GameTypeEnum.ParkourWarrior))
            assertTrue(WebLeaderboardSnapshot.canPublish(game));
        assertFalse(WebLeaderboardSnapshot.canPublish(GameTypeEnum.LaserShowdown));
        CCConfig.WEB_LEADERBOARD_SYNC_ENABLED_GAMES = List.of(" Bingo ", "lasershowdown");
        assertTrue(WebLeaderboardSnapshot.canPublish(GameTypeEnum.LaserShowdown));
        assertTrue(WebLeaderboardSnapshot.canPublish(GameTypeEnum.Bingo));
        assertFalse(WebLeaderboardSnapshot.canPublish(GameTypeEnum.AceRace));
    }
}
