package ink.ziip.championshipscore.command.admin.world;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.command.BaseSubCommand;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.command.*;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.logging.Level;

final class StudioSubCommand extends BaseSubCommand {
    @Override
    public java.util.List<String> onTabComplete(
            CommandSender sender, Command command, String label, String[] args) {
        return args.length == 1
                ? complete(java.util.List.of("open", "publish", "abort", "close"), args[0])
                : java.util.List.of();
    }

    StudioSubCommand(CorePlugin plugin) {
        super(
                plugin,
                "studio",
                MessageConfig.codeText("studio.description"),
                MessageConfig.codeText("studio.usage"),
                ADMIN_PERMISSION);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sendUsage(sender);
            return true;
        }
        var studio = plugin.getStudioSessionManager();
        var id = player.getUniqueId();
        try {
            String result;
            if (args.length == 3
                    && args[0].equalsIgnoreCase("open")
                    && GameTypeEnum.fromCommand(args[1]) != null) {
                result =
                        studio.open(player, GameTypeEnum.fromCommand(args[1]), args[2])
                                .sandbox()
                                .worldName();
            } else if (args.length == 1
                    && studio.activeEditors().contains(id)
                    && args[0].equalsIgnoreCase("publish")) {
                result = studio.publish(id).directory().getFileName().toString();
            } else if (args.length == 1
                    && studio.activeEditors().contains(id)
                    && (args[0].equalsIgnoreCase("abort") || args[0].equalsIgnoreCase("close"))) {
                studio.abort(id);
                result = MessageConfig.codeText("studio.closed");
            } else {
                sendUsage(sender);
                return true;
            }
            CoreMessages.sendAdminSuccess(sender, MessageConfig.codeText("studio.success", result));
        } catch (IOException | RuntimeException failure) {
            plugin.getLogger().log(Level.WARNING, "Studio operation failed", failure);
            CoreMessages.sendAdminError(sender, MessageConfig.codeText("studio.failure"));
        }
        return true;
    }
}
