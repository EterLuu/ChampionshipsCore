package ink.ziip.championshipscore.api.game.spi;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import org.bukkit.entity.Player;

import java.util.UUID;

public interface MapPreparation {
    CorePlugin getPlugin();

    EditorSession getSession(Player player);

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

    boolean currentConnection(Player player, EditorSession session);
}
