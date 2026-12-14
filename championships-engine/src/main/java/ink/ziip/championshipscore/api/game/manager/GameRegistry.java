package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import java.util.Map;

@FunctionalInterface
public interface GameRegistry {
    Map<GameTypeEnum, BaseGameInstanceManager<?>> createAll(CorePlugin plugin);

    interface Key<M extends BaseGameInstanceManager<?>> {
        M resolve(Map<GameTypeEnum, BaseGameInstanceManager<?>> managers);
    }
}
