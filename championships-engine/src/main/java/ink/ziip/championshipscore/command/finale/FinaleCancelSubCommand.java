package ink.ziip.championshipscore.command.finale;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.finale.FinaleGameDefinition;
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

final class FinaleCancelSubCommand extends BaseSubCommand {
    private final FinaleGameDefinition definition;

    FinaleCancelSubCommand(CorePlugin plugin, FinaleGameDefinition definition) {
        super(
                plugin,
                "cancel",
                MessageConfig.codeText("finale-cancel-sub-command.constructor-1"),
                "/cc finale " + definition.commandName() + " cancel");
        this.definition = definition;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 0) {
            sendUsage(sender);
            return true;
        }
        if (plugin.getScheduleManager().stopFinale(definition.gameType()))
            CoreMessages.sendAdminSuccess(
                    sender,
                    EventMessages.FINALE_CANCELLED.replace(
                            "%game%", definition.gameType().toString()));
        else
            CoreMessages.sendAdminInfo(
                    sender,
                    EventMessages.FINALE_NOT_RUNNING.replace(
                            "%game%", definition.gameType().toString()));
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        return Collections.emptyList();
    }
}
