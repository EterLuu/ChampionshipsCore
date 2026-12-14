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
                MessageConfig.codeText("finale-dragon-egg-carnival-main-command.constructor-1"));
        addSubCommand(new FinaleStartSubCommand(plugin, definition));
        addSubCommand(new FinaleDirectStartSubCommand(plugin, definition));
        addSubCommand(new FinaleCancelSubCommand(plugin, definition));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "pause",
                        MessageConfig.codeText(
                                "finale-dragon-egg-carnival-main-command.constructor-2")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "resume",
                        MessageConfig.codeText(
                                "finale-dragon-egg-carnival-main-command.constructor-3")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "restart-round",
                        MessageConfig.codeText(
                                "finale-dragon-egg-carnival-main-command.constructor-4")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "eliminate",
                        MessageConfig.codeText(
                                "finale-dragon-egg-carnival-main-command.constructor-5")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "force-win",
                        MessageConfig.codeText(
                                "finale-dragon-egg-carnival-main-command.constructor-6")));
        addSubCommand(
                new FinaleAreaControlSubCommand(
                        plugin,
                        definition,
                        "stop",
                        MessageConfig.codeText(
                                "finale-dragon-egg-carnival-main-command.constructor-7")));
    }
}
