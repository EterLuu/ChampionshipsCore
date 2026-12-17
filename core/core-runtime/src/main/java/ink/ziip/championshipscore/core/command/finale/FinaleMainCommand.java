package ink.ziip.championshipscore.core.command.finale;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameDefinition;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;

/** Unified entry point for starting and operating championship finales. */
public final class FinaleMainCommand extends BaseMainCommand {
    public FinaleMainCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "finale",
                MessageConfig.codeText("event.finale.command.description"),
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
                                                "event.finale.command.unsupported-command",
                                                definition.gameType()));
                    });
        }
    }
}
