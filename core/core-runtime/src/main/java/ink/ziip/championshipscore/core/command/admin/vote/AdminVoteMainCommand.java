package ink.ziip.championshipscore.core.command.admin.vote;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

public class AdminVoteMainCommand extends BaseMainCommand {
    public AdminVoteMainCommand(RuntimePlugin plugin) {
        super(plugin, "vote", MessageConfig.codeText("admin.command.vote.description"));
        addSubCommand(new AdminVoteStartSubCommand(plugin));
        addSubCommand(new AdminVoteEndSubCommand(plugin));
        addSubCommand(new AdminVotePoolSubCommand(plugin));
    }
}
