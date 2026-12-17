package ink.ziip.championshipscore.core.command.game;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.command.game.start.GameStartMainCommand;
import ink.ziip.championshipscore.core.command.game.stop.GameStopSubCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ServerMessages;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public class GameMainCommand extends BaseMainCommand {
    public GameMainCommand(RuntimePlugin plugin) {
        // Child commands enforce their own permissions. Automated test controls use a
        // dedicated permission and are intentionally separate from server administration.
        super(plugin, "game", MessageConfig.codeText("games.common.command.description"));
        addSubCommand(new GameStartMainCommand(plugin));
        addSubCommand(new GameStopSubCommand(plugin));
        addSubCommand(new TestMainCommand(plugin));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        // The parent node accepts both admin and test permissions so the test child can
        // be reached. Preserve the old root-level access boundary for ordinary players.
        if (!sender.hasPermission(ADMIN_PERMISSION)
                && !sender.hasPermission(TEST_AUTOMATION_PERMISSION)) {
            sender.sendMessage(ServerMessages.NO_PERMISSION);
            return true;
        }
        if (args.length == 0) {
            sendHelp(sender, true);
            return true;
        }
        return super.onCommand(sender, command, label, args);
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION)
                && !sender.hasPermission(TEST_AUTOMATION_PERMISSION)) return List.of();
        return super.onTabComplete(sender, command, label, args);
    }
}
