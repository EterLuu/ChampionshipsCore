package ink.ziip.championshipscore.spi.game;

import ink.ziip.championshipscore.spi.CorePlugin;

import org.bukkit.entity.Player;

import java.util.UUID;

public interface MapPreparation<P extends CorePlugin, T> {
    P getPlugin();

    EditorSession<T> getSession(Player player);

    boolean supports(GameTypeEnum game);

    boolean canStart(GameTypeEnum game, String map);

    boolean canStart(GameTypeEnum game, String map, GameRunMode mode);

    boolean isEditing(UUID id);

    boolean hasActiveSessions();

    default boolean usesWorld(String name) {
        return false;
    }

    void openAreaListGui(Player player, GameTypeEnum game);

    void closeAreaListMenus();

    boolean currentConnection(Player player, EditorSession<T> session);
}
