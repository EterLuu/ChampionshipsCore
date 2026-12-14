package ink.ziip.championshipscore.command.admin;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.command.BaseMainCommand;
import ink.ziip.championshipscore.command.admin.vote.AdminVoteMainCommand;
import ink.ziip.championshipscore.command.admin.world.AdminWorldMainCommand;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

public class AdminMainCommand extends BaseMainCommand {
    public AdminMainCommand(CorePlugin plugin) {
        super(
                plugin,
                "admin",
                MessageConfig.codeText("admin-main-command.constructor-1"),
                ADMIN_PERMISSION);
        addSubCommand(new AdminVoteMainCommand(plugin));
        addSubCommand(new AdminSetMaxPlayerSubCommand(plugin));
        addSubCommand(new AdminSudoSubCommand(plugin));
        addSubCommand(new AdminTeleportationSubCommand(plugin));
        addSubCommand(new AdminReloadSubCommand(plugin));
        addSubCommand(new AdminVisibilitySubCommand(plugin));
        addSubCommand(new AdminWorldMainCommand(plugin));
        addSubCommand(new AdminMuteSubCommand(plugin, AdminMuteSubCommand.Action.MUTE));
        addSubCommand(new AdminMuteSubCommand(plugin, AdminMuteSubCommand.Action.TEMPMUTE));
        addSubCommand(new AdminMuteSubCommand(plugin, AdminMuteSubCommand.Action.UNMUTE));
    }
}
