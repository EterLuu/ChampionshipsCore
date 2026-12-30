package ink.ziip.championshipscore.spi.game;

import ink.ziip.championshipscore.spi.CorePlugin;
import ink.ziip.championshipscore.spi.world.MapInstallRequest;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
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

    void openStudio(Player player);

    void enterSession(Player player, GameTypeEnum game, String map);

    void exitSession(Player player);

    void giveTools(Player player);

    void discardEditor(Player player);

    void createMap(
            CommandSender sender, GameTypeEnum game, String map, String clone, String folder);

    void saveEditor(Player player, boolean publish, boolean stay);

    void saveEditor(Player player, boolean publish);

    void discardDraft(CommandSender sender, GameTypeEnum game, String map);

    void installMap(CommandSender sender, MapInstallRequest request);

    void upgradeWorlds(CommandSender sender, List<MapTemplateId> ids, boolean dryRun);

    void rollback(CommandSender sender, GameTypeEnum game, String map);

    void importWorld(CommandSender sender, GameTypeEnum game, String map, String world);

    boolean currentConnection(Player player, EditorSession<T> session);
}
