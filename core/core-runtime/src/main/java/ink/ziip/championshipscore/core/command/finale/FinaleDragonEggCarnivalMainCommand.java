package ink.ziip.championshipscore.core.command.finale;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameDefinition;

final class FinaleDragonEggCarnivalMainCommand extends BaseMainCommand {
    FinaleDragonEggCarnivalMainCommand(RuntimePlugin plugin, FinaleGameDefinition definition) {
        super(
                plugin,
                definition.commandName(),
                MessageConfig.codeText("event.finale.command.dragon-egg-carnival.description"));
        addSubCommand(new FinaleStartSubCommand(plugin, definition));
        addSubCommand(new FinaleDirectStartSubCommand(plugin, definition));
        addSubCommand(new FinaleCancelSubCommand(plugin, definition));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "pause",
                        MessageConfig.codeText("event.finale.command.dragon-egg-carnival.usage")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "resume",
                        MessageConfig.codeText(
                                "event.finale.command.dragon-egg-carnival.constructor-3")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "restart-round",
                        MessageConfig.codeText(
                                "event.finale.command.dragon-egg-carnival.constructor-4")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "eliminate",
                        MessageConfig.codeText(
                                "event.finale.command.dragon-egg-carnival.constructor-5")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "force-win",
                        MessageConfig.codeText(
                                "event.finale.command.dragon-egg-carnival.constructor-6")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "stop",
                        MessageConfig.codeText(
                                "event.finale.command.dragon-egg-carnival.constructor-7")));
    }
}
