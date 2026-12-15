package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.manager.ScopedEventRouter;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.event.player.PlayerMoveEvent;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/** Transitional adapter for games with a permanent listener and a mutable area roster. */
public abstract class BaseGameInstance extends ArenaSlot<BaseGameConfig> {
    protected final GameInstanceHandler gameInstanceHandler;
    protected BaseListener gameHandler;

    public BaseGameInstance(
            RuntimePlugin plugin, GameTypeEnum type, BaseListener listener, BaseGameConfig config) {
        super(plugin, type, config, true);
        gameHandler = Objects.requireNonNull(listener);
        gameInstanceHandler = new GameInstanceHandler(plugin, this);
    }

    protected BaseGameInstance(RuntimePlugin plugin, GameTypeEnum type, BaseGameConfig config) {
        super(plugin, type, config, false);
        gameInstanceHandler = null;
    }

    public abstract BaseListener getGameHandler();

    @Override
    protected void bindLegacyHandlers(ScopedEventRouter router) {
        if (gameHandler != null) router.bind(this, gameInstanceHandler, gameHandler);
    }

    @Override
    public final void routePlayerMoveLow(@NotNull PlayerMoveEvent event) {
        if (gameHandler == null) return;
        gameInstanceHandler.handleRoutedPlayerMoveLow(event);
        if (!plugin.getGameManager()
                .getSpectatorManager()
                .isExcludedFromGameplay(event.getPlayer().getUniqueId()))
            gameHandler.handleRoutedPlayerMoveLow(event);
    }

    @Override
    public final void routePlayerMoveNormal(@NotNull PlayerMoveEvent event) {
        if (gameHandler == null) return;
        if (!plugin.getGameManager()
                .getSpectatorManager()
                .isExcludedFromGameplay(event.getPlayer().getUniqueId()))
            gameHandler.handleRoutedPlayerMoveNormal(event);
    }

    @Override
    public final void routePlayerMoveHigh(@NotNull PlayerMoveEvent event) {
        if (gameHandler == null) return;
        if (!plugin.getGameManager()
                .getSpectatorManager()
                .isExcludedFromGameplay(event.getPlayer().getUniqueId()))
            gameHandler.handleRoutedPlayerMoveHigh(event);
    }
}
