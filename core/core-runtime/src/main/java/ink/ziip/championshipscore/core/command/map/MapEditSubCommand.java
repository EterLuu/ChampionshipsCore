package ink.ziip.championshipscore.core.command.map;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.setup.StudioMapCatalog;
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
        if (!(sender instanceof Player player) || args.length < 1 || args.length > 2) {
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
        if (args.length == 1) plugin.getPrepareSessionManager().openAreaListGui(player, game);
        else plugin.getPrepareSessionManager().enterSession(player, game, args[1]);
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) return filterStartsWith(supportedGames(), args[0]);
        if (args.length == 2)
            return complete(StudioMapCatalog.names(plugin, parseGame(args[0])), args[1]);
        return Collections.emptyList();
    }

    private List<String> supportedGames() {
        List<String> names = new ArrayList<>();
        for (GameTypeEnum game : GameTypeEnum.values()) {
            if (plugin.getPrepareSessionManager().supports(game)) names.add(game.commandName());
        }
        return names;
    }

    private String supportedNames() {
        return String.join(", ", supportedGames());
    }

    private static @Nullable GameTypeEnum parseGame(@NotNull String raw) {
        return GameTypeEnum.fromCommand(raw);
    }
}
