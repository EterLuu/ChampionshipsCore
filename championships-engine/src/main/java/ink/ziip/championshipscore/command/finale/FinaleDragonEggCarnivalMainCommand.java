package ink.ziip.championshipscore.command.finale;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.finale.FinaleGameDefinition;
import ink.ziip.championshipscore.command.BaseMainCommand;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

final class FinaleDragonEggCarnivalMainCommand extends BaseMainCommand {
    FinaleDragonEggCarnivalMainCommand(CorePlugin plugin, FinaleGameDefinition definition) {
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
