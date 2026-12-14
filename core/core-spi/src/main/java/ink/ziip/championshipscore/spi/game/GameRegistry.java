package ink.ziip.championshipscore.spi.game;

import ink.ziip.championshipscore.spi.CorePlugin;

import java.util.Map;

/** Typed construction and lookup share one registry of managers. */
@FunctionalInterface
public interface GameRegistry<P extends CorePlugin, M> {
    Map<GameTypeEnum, M> createAll(P plugin);

    interface Key<M> {
        GameTypeEnum game();

        Class<M> type();
    }
}
