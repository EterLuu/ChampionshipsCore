package ink.ziip.championshipscore.command.event;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.command.BaseSubCommand;
import ink.ziip.championshipscore.configuration.config.message.EventMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

public final class EventStopSubCommand extends BaseSubCommand {
    public EventStopSubCommand(CorePlugin plugin) {
        super(
                plugin,
                "stop",
                MessageConfig.codeText("event-stop-sub-command.constructor-1"),
                MessageConfig.codeText("event-stop-sub-command.constructor-2"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 1) {
            sendUsage(sender);
            return true;
        }
        GameTypeEnum game = EventCommandSupport.parse(args[0]);
        if (game == null
                || !plugin.getGameManager().isGameEnabled(game)
                || !EventCommandSupport.canSchedule(plugin, game)) {
            CoreMessages.sendAdminError(sender, EventMessages.EVENT_STOP_UNAVAILABLE);
            return true;
        }
        if (plugin.getScheduleManager().stopFormalEvent(game))
            CoreMessages.sendAdminSuccess(
                    sender, EventMessages.EVENT_STOPPED.replace("%game%", game.name()));
        else
            CoreMessages.sendAdminInfo(
                    sender, EventMessages.EVENT_NOT_RUNNING.replace("%game%", game.name()));
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1)
            return filterStartsWith(EventCommandSupport.enabledFormalGames(plugin), args[0]);
        return Collections.emptyList();
    }
}
