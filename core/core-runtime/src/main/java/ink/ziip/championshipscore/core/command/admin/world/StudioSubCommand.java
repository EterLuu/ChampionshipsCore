package ink.ziip.championshipscore.core.command.admin.world;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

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

    StudioSubCommand(RuntimePlugin plugin) {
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
            java.util.concurrent.CompletableFuture<String> result;
            if (args.length == 3
                    && args[0].equalsIgnoreCase("open")
                    && GameTypeEnum.fromCommand(args[1]) != null) {
                result =
                        studio.open(player, GameTypeEnum.fromCommand(args[1]), args[2])
                                .thenApply(session -> session.sandbox().worldName());
            } else if (args.length == 1
                    && studio.activeEditors().contains(id)
                    && args[0].equalsIgnoreCase("publish")) {
                result =
                        studio.publish(id)
                                .thenApply(bundle -> bundle.directory().getFileName().toString());
            } else if (args.length == 1
                    && studio.activeEditors().contains(id)
                    && (args[0].equalsIgnoreCase("abort") || args[0].equalsIgnoreCase("close"))) {
                studio.abort(id);
                result =
                        java.util.concurrent.CompletableFuture.completedFuture(
                                MessageConfig.codeText("studio.closed"));
            } else {
                sendUsage(sender);
                return true;
            }
            result.whenComplete(
                    (value, error) -> {
                        if (!player.isOnline() || plugin.getServer().getPlayer(id) != player)
                            return;
                        if (error == null)
                            CoreMessages.sendAdminSuccess(
                                    sender, MessageConfig.codeText("studio.success", value));
                        else {
                            plugin.getLogger().log(Level.WARNING, "Studio operation failed", error);
                            CoreMessages.sendAdminError(
                                    sender, MessageConfig.codeText("studio.failure"));
                        }
                    });
        } catch (IOException | RuntimeException failure) {
            plugin.getLogger().log(Level.WARNING, "Studio operation failed", failure);
            CoreMessages.sendAdminError(sender, MessageConfig.codeText("studio.failure"));
        }
        return true;
    }
}
