package ink.ziip.championshipscore.core.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

class GameTabCompletionTest {
    @Test
    void gameNamesContainOnlyEnabledGames() {
        assertEquals(
                List.of("bingo", "tntrun"),
                GameTabCompletion.gameNames(EnumSet.of(GameTypeEnum.TNTRun, GameTypeEnum.Bingo)));
    }

    @Test
    void mapsDisappearWhenTheirGameIsDisabled() {
        List<String> maps = List.of("sample", "factory");

        assertEquals(
                List.of(),
                GameTabCompletion.mapNames(
                        GameTypeEnum.ParkourTag, EnumSet.of(GameTypeEnum.Bingo), maps));
        assertEquals(
                List.of("factory", "sample"),
                GameTabCompletion.mapNames(
                        GameTypeEnum.ParkourTag,
                        EnumSet.of(GameTypeEnum.Bingo, GameTypeEnum.ParkourTag),
                        maps));
    }
}
