package ink.ziip.championshipscore.command.event;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.command.BaseMainCommand;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

/** Formal tournament lifecycle. Direct one-off games remain under {@code /cc game start}. */
public final class EventMainCommand extends BaseMainCommand {
    public EventMainCommand(CorePlugin plugin) {
        super(
                plugin,
                "event",
                MessageConfig.codeText("event-main-command.constructor-1"),
                ADMIN_PERMISSION);
        addSubCommand(new EventStartSubCommand(plugin));
        addSubCommand(new EventStopSubCommand(plugin));
        addSubCommand(new EventResetSubCommand(plugin));
        addSubCommand(new EventUndoSubCommand(plugin));
        addSubCommand(new EventTeamsMainCommand(plugin));
        addSubCommand(new EventTeamImportSubCommand(plugin, true));
        addSubCommand(new EventExportSubCommand(plugin));
    }
}
