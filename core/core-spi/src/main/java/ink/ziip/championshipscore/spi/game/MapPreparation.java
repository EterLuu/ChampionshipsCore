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

    void openStudio(Player player);

    void enterSession(Player player, GameTypeEnum game, String map);

    void exitSession(Player player);

    void giveTools(Player player);

    void discardEditor(Player player);

    void createMap(
            org.bukkit.command.CommandSender sender,
            GameTypeEnum game,
            String map,
            String clone,
            String folder);

    void saveEditor(Player player, boolean publish, boolean stay);

    void saveEditor(Player player, boolean publish);

    void discardDraft(org.bukkit.command.CommandSender sender, GameTypeEnum game, String map);

    void upgradeMaps(org.bukkit.command.CommandSender sender, String target, String mode);

    void upgradeWorlds(
            org.bukkit.command.CommandSender sender,
            java.util.List<ink.ziip.championshipscore.spi.world.MapTemplateId> ids,
            boolean dryRun);

    void rollback(org.bukkit.command.CommandSender sender, GameTypeEnum game, String map);

    void importWorld(
            org.bukkit.command.CommandSender sender, GameTypeEnum game, String map, String world);

    boolean currentConnection(Player player, EditorSession<T> session);
}
