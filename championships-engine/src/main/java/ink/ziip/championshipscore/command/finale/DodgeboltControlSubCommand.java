package ink.ziip.championshipscore.command.finale;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.spi.FinaleGameAdapter;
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

final class DodgeboltControlSubCommand extends BaseSubCommand {
    DodgeboltControlSubCommand(CorePlugin plugin, String name, String description) {
        super(
                plugin,
                name,
                description,
                MessageConfig.codeText("dodgebolt-control-sub-command.constructor-1", name));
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
        var area = plugin.getGameManager().getAreaManager(GameTypeEnum.Dodgebolt).getArea(args[0]);
        if (!(area instanceof FinaleGameAdapter finale)) {
            CoreMessages.sendAdminError(sender, EventMessages.FINALE_DODGEBOLT_AREA_MISSING);
            return true;
        }
        boolean success =
                switch (commandName) {
                    case "pause" -> finale.pauseMatch();
                    case "resume" -> finale.resumeMatch();
                    case "restart-round" -> finale.restartCurrentRound();
                    case "stop" -> finale.stopMatch();
                    default -> false;
                };
        if (success)
            CoreMessages.sendAdminSuccess(
                    sender,
                    EventMessages.FINALE_DODGEBOLT_CONTROL_EXECUTED.replace(
                            "%command%", commandName));
        else
            CoreMessages.sendAdminError(
                    sender, EventMessages.FINALE_DODGEBOLT_CONTROL_STATE_DENIED);
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1)
            return filterStartsWith(
                    plugin.getGameManager()
                            .getAreaManager(
                                    ink.ziip.championshipscore.api.game.model.GameTypeEnum
                                            .Dodgebolt)
                            .getAreaNameList(),
                    args[0]);
        return Collections.emptyList();
    }
}
