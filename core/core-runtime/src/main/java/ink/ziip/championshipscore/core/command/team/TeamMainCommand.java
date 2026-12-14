package ink.ziip.championshipscore.core.command.team;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.command.member.MemberMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.team.gui.TeamManagementMenu;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class TeamMainCommand extends BaseMainCommand {
    private final TeamManagementMenu menu;

    public TeamMainCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "team",
                MessageConfig.codeText("team-main-command.constructor-1"),
                TEST_PERMISSION);
        menu = new TeamManagementMenu(plugin);
        addSubCommand(new TeamAddSubCommand(plugin));
        addSubCommand(new TeamDeleteSubCommand(plugin));
        addSubCommand(new TeamInfoSubCommand(plugin));
        addSubCommand(new TeamListSubCommand(plugin));
        addSubCommand(new TeamTeleportationSubCommand(plugin));
        addSubCommand(new TeamTestSubCommand(plugin));
        addSubCommand(new MemberMainCommand(plugin));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 0) {
            if (sender.hasPermission(ADMIN_PERMISSION) && sender instanceof Player player) {
                menu.openOverview(player, 0);
            } else {
                super.onCommand(sender, command, label, args);
            }
            return true;
        }
        return super.onCommand(sender, command, label, args);
    }

    @Override
    protected boolean canUse(@NotNull CommandSender sender, @NotNull BaseMainCommand subCommand) {
        if ("test".equalsIgnoreCase(subCommand.getCommandName()))
            return sender.hasPermission(TEST_PERMISSION) || sender.hasPermission(ADMIN_PERMISSION);
        return sender.hasPermission(ADMIN_PERMISSION);
    }
}
