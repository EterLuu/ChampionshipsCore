package ink.ziip.championshipscore.games.registry;

import static org.junit.jupiter.api.Assertions.assertSame;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

final class GameModuleTest {
    @Test
    void everyGameHasOneMatchingDefinition() {
        for (var game : GameTypeEnum.values()) assertSame(game, GameModule.definition(game).game());
    }
}
