package ink.ziip.championshipscore.spi.game;

import java.util.ServiceLoader;

/** Display names are optional for standalone consumers of the game contracts. */
public interface GameLabels {
    GameLabels PROVIDER =
            ServiceLoader.load(GameLabels.class, GameLabels.class.getClassLoader())
                    .findFirst()
                    .orElseGet(() -> new GameLabels() {});

    default String name(GameTypeEnum game) {
        return game.name();
    }

    default String englishName(GameTypeEnum game) {
        return null;
    }

    default String stage(GameStageEnum stage) {
        return stage.name();
    }
}
