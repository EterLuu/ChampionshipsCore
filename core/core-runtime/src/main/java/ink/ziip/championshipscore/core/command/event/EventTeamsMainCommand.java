package ink.ziip.championshipscore.core.command.event;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

public final class EventTeamsMainCommand extends BaseMainCommand {
    public EventTeamsMainCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "teams",
                MessageConfig.codeText("event-teams-main-command.constructor-1"),
                ADMIN_PERMISSION);
        addSubCommand(new EventTeamImportSubCommand(plugin));
    }
}
