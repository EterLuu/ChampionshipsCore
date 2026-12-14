package ink.ziip.championshipscore.core.command.map;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Opens the map preparation UI and loads a disabled game's manager on demand. */
public final class MapEditSubCommand extends BaseSubCommand {
    public MapEditSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "edit",
                MessageConfig.codeText("map-edit-sub-command.constructor-1"),
                MessageConfig.codeText("map-edit-sub-command.constructor-2"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (!(sender instanceof Player player) || args.length != 1) {
            sendUsage(sender);
            return true;
        }
        GameTypeEnum game = parseGame(args[0]);
        if (game == null) {
            CoreMessages.sendAdminError(
                    sender,
                    MapEditorMessages.MAP_EDITOR_COMMAND_UNKNOWN_GAME.replace(
                            "%games%", supportedNames()));
            return true;
        }
        if (!plugin.getPrepareSessionManager().supports(game)) {
            CoreMessages.sendAdminError(
                    sender,
                    MapEditorMessages.MAP_EDITOR_COMMAND_UNSUPPORTED_GAME.replace(
                            "%games%", supportedNames()));
            return true;
        }
        BaseGameInstanceManager<?> manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null) {
            CoreMessages.sendAdminError(sender, MapEditorMessages.MAP_EDITOR_COMMAND_NO_MANAGER);
            return true;
        }
        if (plugin.getGameManager().isGameManagerLoaded(game)) {
            plugin.getPrepareSessionManager().openAreaListGui(player, game);
            return true;
        }

        CoreMessages.sendAdminInfo(player, MapEditorMessages.MAP_EDITOR_COMMAND_LOADING_DISABLED);
        if (!plugin.getGameManager().loadGameForEditing(game)) {
            CoreMessages.sendAdminError(
                    sender, MapEditorMessages.MAP_EDITOR_COMMAND_MANAGER_LOAD_FAILED);
            return true;
        }
        plugin.getServer()
                .getScheduler()
                .runTaskLater(
                        plugin,
                        () -> plugin.getPrepareSessionManager().openAreaListGui(player, game),
                        2L);
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) return filterStartsWith(supportedGames(true), args[0]);
        return Collections.emptyList();
    }

    private List<String> supportedGames(boolean enabledOnly) {
        List<String> names = new ArrayList<>();
        for (GameTypeEnum game : GameTypeEnum.values()) {
            if ((!enabledOnly || plugin.getGameManager().isGameEnabled(game))
                    && plugin.getPrepareSessionManager().supports(game))
                names.add(game.commandName());
        }
        return names;
    }

    private String supportedNames() {
        return String.join(", ", supportedGames(false));
    }

    private static @Nullable GameTypeEnum parseGame(@NotNull String raw) {
        return GameTypeEnum.fromCommand(raw);
    }
}
