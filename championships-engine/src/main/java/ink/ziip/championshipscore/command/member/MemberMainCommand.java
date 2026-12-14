package ink.ziip.championshipscore.command.member;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.command.BaseMainCommand;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

public class MemberMainCommand extends BaseMainCommand {
    public MemberMainCommand(CorePlugin plugin) {
        super(plugin, "member", MessageConfig.codeText("member-main-command.constructor-1"));
        addSubCommand(new MemberAddSubCommand(plugin));
        addSubCommand(new MemberDeleteSubCommand(plugin));
    }
}
