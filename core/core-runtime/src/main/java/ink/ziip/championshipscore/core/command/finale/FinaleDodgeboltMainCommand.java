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
                MessageConfig.codeText("event.finale.command.dodgebolt.description"));
        addSubCommand(new FinaleStartSubCommand(plugin, definition));
        addSubCommand(new FinaleDirectStartSubCommand(plugin, definition));
        addSubCommand(new FinaleCancelSubCommand(plugin, definition));
        addSubCommand(
                new DodgeboltControlSubCommand(
                        plugin,
                        "pause",
                        MessageConfig.codeText(
                                "event.finale.command.dodgebolt.pause-description")));
        addSubCommand(
                new DodgeboltControlSubCommand(
                        plugin,
                        "resume",
                        MessageConfig.codeText(
                                "event.finale.command.dodgebolt.resume-description")));
        addSubCommand(
                new DodgeboltControlSubCommand(
                        plugin,
                        "restart-round",
                        MessageConfig.codeText(
                                "event.finale.command.dodgebolt.restart-description")));
        addSubCommand(new DodgeboltEliminateSubCommand(plugin));
        addSubCommand(new DodgeboltForceWinSubCommand(plugin));
        addSubCommand(
                new DodgeboltControlSubCommand(
                        plugin,
                        "stop",
                        MessageConfig.codeText(
                                "event.finale.command.dodgebolt.abort-description")));
    }
}
