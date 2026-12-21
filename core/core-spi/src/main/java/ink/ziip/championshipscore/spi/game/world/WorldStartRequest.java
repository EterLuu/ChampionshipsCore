package ink.ziip.championshipscore.spi.game.world;

import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.List;

public interface WorldStartRequest<T> {
    GameTypeEnum game();

    String area();

    GameRunMode runMode();

    List<T> teams();

    default boolean showIntroduction() {
        return false;
    }
}
