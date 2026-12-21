package ink.ziip.championshipscore.core.game.start;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.util.List;

class GameStartRulesTest {
    @Test
    void mineHuntRequiresTwoFactionsAndAtLeastTwoDailyPlayers() {
        for (var mode : ink.ziip.championshipscore.spi.game.GameRunMode.values()) {
            assertEquals(
                    mode == ink.ziip.championshipscore.spi.game.GameRunMode.DAILY,
                    GameStartRules.mineHuntRoster(mode, 2, 2));
            assertFalse(GameStartRules.mineHuntRoster(mode, 1, 2));
            assertFalse(GameStartRules.mineHuntRoster(mode, 3, 6));
            assertFalse(GameStartRules.mineHuntRoster(mode, 2, 1));
        }
    }

    @Test
    void everyGameHasAStartTopologyIncludingAllFinals() {
        for (GameTypeEnum game : GameTypeEnum.values())
            assertNotNull(GameStartRules.topology(game));
        for (GameTypeEnum game :
                List.of(GameTypeEnum.BattleBox, GameTypeEnum.ParkourTag, GameTypeEnum.LaserBox)) {
            GameStartRules.validateTeamCount(game, 6);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> GameStartRules.validateTeamCount(game, 3));
        }
        for (GameTypeEnum game :
                List.of(
                        GameTypeEnum.Dodgebolt,
                        GameTypeEnum.SulfurSoccer,
                        GameTypeEnum.DragonEggCarnival)) {
            GameStartRules.validateTeamCount(game, 2);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> GameStartRules.validateTeamCount(game, 4));
        }
    }
}
