package ink.ziip.championshipscore.core.command.finale;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameDefinition;

final class FinaleDodgeboltMainCommand extends BaseMainCommand {
    FinaleDodgeboltMainCommand(RuntimePlugin plugin, FinaleGameDefinition definition) {
        super(
                plugin,
                definition.commandName(),
                MessageConfig.codeText("finale-dodgebolt-main-command.constructor-1"));
        addSubCommand(new FinaleStartSubCommand(plugin, definition));
        addSubCommand(new FinaleDirectStartSubCommand(plugin, definition));
        addSubCommand(new FinaleCancelSubCommand(plugin, definition));
        addSubCommand(
                new DodgeboltControlSubCommand(
                        plugin,
                        "pause",
                        MessageConfig.codeText("finale-dodgebolt-main-command.constructor-2")));
        addSubCommand(
                new DodgeboltControlSubCommand(
                        plugin,
                        "resume",
                        MessageConfig.codeText("finale-dodgebolt-main-command.constructor-3")));
        addSubCommand(
                new DodgeboltControlSubCommand(
                        plugin,
                        "restart-round",
                        MessageConfig.codeText("finale-dodgebolt-main-command.constructor-4")));
        addSubCommand(new DodgeboltEliminateSubCommand(plugin));
        addSubCommand(new DodgeboltForceWinSubCommand(plugin));
        addSubCommand(
                new DodgeboltControlSubCommand(
                        plugin,
                        "stop",
                        MessageConfig.codeText("finale-dodgebolt-main-command.constructor-5")));
    }
}
