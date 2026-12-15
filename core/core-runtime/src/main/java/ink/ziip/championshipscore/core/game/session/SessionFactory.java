package ink.ziip.championshipscore.core.game.session;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;

@FunctionalInterface
public interface SessionFactory<C extends BaseGameConfig> {
    MatchSession<C> create(SessionContext<C> context);
}
