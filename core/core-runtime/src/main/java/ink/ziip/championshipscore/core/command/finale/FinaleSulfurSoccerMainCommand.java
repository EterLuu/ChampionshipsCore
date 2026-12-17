package ink.ziip.championshipscore.core.command.finale;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameDefinition;

final class FinaleSulfurSoccerMainCommand extends BaseMainCommand {
    FinaleSulfurSoccerMainCommand(RuntimePlugin plugin, FinaleGameDefinition definition) {
        super(
                plugin,
                definition.commandName(),
                MessageConfig.codeText("event.finale.command.sulfur-soccer.description"));
        addSubCommand(new FinaleStartSubCommand(plugin, definition));
        addSubCommand(new FinaleDirectStartSubCommand(plugin, definition));
        addSubCommand(new FinaleCancelSubCommand(plugin, definition));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "pause",
                        MessageConfig.codeText(
                                "event.finale.command.sulfur-soccer.pause-description")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "resume",
                        MessageConfig.codeText(
                                "event.finale.command.sulfur-soccer.resume-description")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "restart-round",
                        MessageConfig.codeText(
                                "event.finale.command.sulfur-soccer.restart-description")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "eliminate",
                        MessageConfig.codeText(
                                "event.finale.command.sulfur-soccer.eliminate-description")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "force-win",
                        MessageConfig.codeText(
                                "event.finale.command.sulfur-soccer.force-win-description")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "stop",
                        MessageConfig.codeText(
                                "event.finale.command.sulfur-soccer.abort-description")));
    }
}
