package ink.ziip.championshipscore.core.command.member;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

public class MemberMainCommand extends BaseMainCommand {
    public MemberMainCommand(RuntimePlugin plugin) {
        super(plugin, "member", MessageConfig.codeText("team.member.command.description"));
        addSubCommand(new MemberAddSubCommand(plugin));
        addSubCommand(new MemberDeleteSubCommand(plugin));
    }
}
