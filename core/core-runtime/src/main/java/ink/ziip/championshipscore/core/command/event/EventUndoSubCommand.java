package ink.ziip.championshipscore.core.command.event;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

public final class EventUndoSubCommand extends BaseSubCommand {
    public EventUndoSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "undo",
                MessageConfig.codeText("event-undo-sub-command.constructor-1"),
                "/cc event undo --confirm");
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 1 || !args[0].equalsIgnoreCase("--confirm")) {
            sendUsage(sender);
            return true;
        }
        plugin.getScheduleManager()
                .undoLatestGame()
                .whenComplete(
                        (result, failure) -> {
                            if (!plugin.isLoaded()) return;
                            if (failure != null) {
                                plugin.getLogger()
                                        .log(
                                                java.util.logging.Level.SEVERE,
                                                "Event undo failed",
                                                failure);
                                CoreMessages.sendAdminError(
                                        sender, EventMessages.EVENT_UNDO_FAILED);
                            } else if (result.isEmpty())
                                CoreMessages.sendAdminError(
                                        sender, EventMessages.EVENT_UNDO_UNAVAILABLE);
                            else
                                CoreMessages.sendAdminSuccess(
                                        sender,
                                        EventMessages.EVENT_UNDO_DONE.replace(
                                                "%game%", result.get().name()));
                        });
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) return complete(List.of("--confirm"), args[0]);
        return Collections.emptyList();
    }
}
