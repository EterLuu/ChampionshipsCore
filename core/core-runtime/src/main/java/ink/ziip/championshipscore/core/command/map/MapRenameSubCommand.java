package ink.ziip.championshipscore.core.command.map;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.area.rename.MapRenameService;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

/** /cc map rename <game> <old> <new> */
public final class MapRenameSubCommand extends BaseSubCommand {
    private final MapRenameService renameService;

    public MapRenameSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "rename",
                MessageConfig.codeText("studio.command.rename.description"),
                MessageConfig.codeText("studio.command.rename.usage"));
        renameService = new MapRenameService(plugin);
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 3) {
            sendUsage(sender);
            return true;
        }
        GameTypeEnum game = parseGame(args[0]);
        if (game == null
                || !ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.isTemplateManaged(
                        game)) {
            CoreMessages.sendAdminError(
                    sender,
                    MapEditorMessages.MAP_EDITOR_COMMAND_UNKNOWN_GAME.replace(
                            "%games%", String.join(", ", allGameNames())));
            return true;
        }
        if (!plugin.getGameManager().isGameManagerLoaded(game)) {
            CoreMessages.sendAdminInfo(
                    sender, MapEditorMessages.MAP_EDITOR_COMMAND_LOADING_FOR_RENAME);
            if (!plugin.getGameManager().loadGameForEditing(game)) {
                CoreMessages.sendAdminError(
                        sender, MapEditorMessages.MAP_EDITOR_COMMAND_MANAGER_LOAD_FAILED);
                return true;
            }
            plugin.getServer()
                    .getScheduler()
                    .runTaskLater(
                            plugin, () -> renameService.rename(sender, game, args[1], args[2]), 2L);
            return true;
        }
        renameService.rename(sender, game, args[1], args[2]);
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) return filterStartsWith(gameNames(), args[0]);
        if (args.length == 2) {
            GameTypeEnum game = parseGame(args[0]);
            return filterStartsWith(enabledAreaNames(game), args[1]);
        }
        return Collections.emptyList();
    }

    private List<String> gameNames() {
        return enabledGameNames().stream()
                .filter(
                        n ->
                                ink.ziip.championshipscore.spi.world.TemplateConsumptionMode
                                        .isTemplateManaged(parseGame(n)))
                .toList();
    }

    private List<String> allGameNames() {
        return java.util.Arrays.stream(GameTypeEnum.values())
                .filter(
                        ink.ziip.championshipscore.spi.world.TemplateConsumptionMode
                                ::isTemplateManaged)
                .map(GameTypeEnum::commandName)
                .toList();
    }

    private static @Nullable GameTypeEnum parseGame(@NotNull String raw) {
        return GameTypeEnum.fromCommand(raw);
    }
}
