package ink.ziip.championshipscore.command.finale;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.finale.FinaleGameDefinition;
import ink.ziip.championshipscore.api.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.command.BaseMainCommand;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

/** Unified entry point for starting and operating championship finales. */
public final class FinaleMainCommand extends BaseMainCommand {
    public FinaleMainCommand(CorePlugin plugin) {
        super(
                plugin,
                "finale",
                MessageConfig.codeText("finale-main-command.constructor-1"),
                ADMIN_PERMISSION);
        for (FinaleGameDefinition definition : FinaleGameRegistry.definitions()) {
            addGameSubCommand(
                    definition.gameType(),
                    switch (definition.gameType()) {
                        case Dodgebolt -> new FinaleDodgeboltMainCommand(plugin, definition);
                        case DragonEggCarnival ->
                                new FinaleDragonEggCarnivalMainCommand(plugin, definition);
                        case SulfurSoccer -> new FinaleSulfurSoccerMainCommand(plugin, definition);
                        default ->
                                throw new IllegalStateException(
                                        MessageConfig.codeText(
                                                "finale-main-command.constructor-2",
                                                definition.gameType()));
                    });
        }
    }
}
