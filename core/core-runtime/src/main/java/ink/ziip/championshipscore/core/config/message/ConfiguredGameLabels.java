package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.spi.game.GameLabels;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

/** Read the current catalog on each request so reloads also update enum labels. */
public final class ConfiguredGameLabels implements GameLabels {
    @Override
    public String name(GameTypeEnum game) {
        return MessageConfig.gameDisplay(game).name();
    }

    @Override
    public String englishName(GameTypeEnum game) {
        return MessageConfig.gameDisplay(game).englishName();
    }

    @Override
    public String stage(GameStageEnum stage) {
        return switch (stage) {
            case WAITING -> GameMessages.AREA_STATUS_WAITING;
            case LOADING -> GameMessages.AREA_STATUS_LOADING;
            case PREPARATION -> GameMessages.AREA_STATUS_PREPARATION;
            case COUNTDOWN -> GameMessages.AREA_STATUS_COUNTDOWN;
            case PROGRESS -> GameMessages.AREA_STATUS_PROGRESS;
            case STOPPING -> GameMessages.AREA_STATUS_STOPPING;
            case END -> GameMessages.AREA_STATUS_END;
        };
    }
}
