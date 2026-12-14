package ink.ziip.championshipscore.core.command.member;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

public class MemberMainCommand extends BaseMainCommand {
    public MemberMainCommand(RuntimePlugin plugin) {
        super(plugin, "member", MessageConfig.codeText("member-main-command.constructor-1"));
        addSubCommand(new MemberAddSubCommand(plugin));
        addSubCommand(new MemberDeleteSubCommand(plugin));
    }
}
