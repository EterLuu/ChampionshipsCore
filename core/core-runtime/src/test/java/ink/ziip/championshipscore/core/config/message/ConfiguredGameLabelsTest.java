package ink.ziip.championshipscore.core.config.message;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ConfigurationStateExtension.class)
class ConfiguredGameLabelsTest {
    @Test
    void reloadUpdatesExistingGameAndStageLabels() {
        GameMessages.GAME_BINGO = "first";
        GameMessages.GAME_EN_BINGO = "English";
        GameMessages.AREA_STATUS_WAITING = "ready";
        assertEquals("first", GameTypeEnum.Bingo.toString());
        assertEquals("English", GameTypeEnum.Bingo.englishName());
        assertEquals("ready", GameStageEnum.WAITING.toString());
        GameMessages.GAME_BINGO = "second";
        GameMessages.GAME_EN_BINGO = null;
        GameMessages.AREA_STATUS_WAITING = "queue";
        assertEquals("second", GameTypeEnum.Bingo.toString());
        assertEquals("Bingo", GameTypeEnum.Bingo.englishName());
        assertEquals("queue", GameStageEnum.WAITING.toString());
    }
}
