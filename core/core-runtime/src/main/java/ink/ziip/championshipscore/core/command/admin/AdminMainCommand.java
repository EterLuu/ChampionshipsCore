package ink.ziip.championshipscore.core.command.admin;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.command.admin.vote.AdminVoteMainCommand;
import ink.ziip.championshipscore.core.command.admin.world.AdminWorldMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

public class AdminMainCommand extends BaseMainCommand {
    public AdminMainCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "admin",
                MessageConfig.codeText("admin.command.description"),
                ADMIN_PERMISSION);
        addSubCommand(new AdminVoteMainCommand(plugin));
        addSubCommand(new AdminMatchSubCommand(plugin));
        addSubCommand(new AdminSetMaxPlayerSubCommand(plugin));
        addSubCommand(new AdminSudoSubCommand(plugin));
        addSubCommand(new AdminTeleportationSubCommand(plugin));
        addSubCommand(new AdminReloadSubCommand(plugin));
        addSubCommand(new AdminMapInstallSubCommand(plugin));
        addSubCommand(new AdminVisibilitySubCommand(plugin));
        addSubCommand(new AdminWorldMainCommand(plugin));
        addSubCommand(new AdminMuteSubCommand(plugin, AdminMuteSubCommand.Action.MUTE));
        addSubCommand(new AdminMuteSubCommand(plugin, AdminMuteSubCommand.Action.TEMPMUTE));
        addSubCommand(new AdminMuteSubCommand(plugin, AdminMuteSubCommand.Action.UNMUTE));
    }
}
