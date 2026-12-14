package ink.ziip.championshipscore.core.command.admin;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class AdminSudoSubCommand extends BaseSubCommand {
    public AdminSudoSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "sudo",
                MessageConfig.codeText("admin-sudo-sub-command.constructor-1"),
                MessageConfig.codeText("admin-sudo-sub-command.constructor-2"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length < 2) {
            sendUsage(sender);
            return true;
        }
        String[] split = Arrays.copyOfRange(args, 1, args.length);
        String commands = String.join(" ", split);

        if (args[0].equalsIgnoreCase("all")) {
            int affected = 0;
            for (Player player : Bukkit.getOnlinePlayers()) {
                player.performCommand(commands);
                affected++;
            }
            CoreMessages.sendAdminSuccess(
                    sender,
                    AdminMessages.ADMIN_SUDO_ALL.replace("%count%", String.valueOf(affected)));
            return true;
        }

        ChampionshipTeam team = plugin.getTeamManager().getTeam(args[0]);
        if (team == null) {
            CoreMessages.sendAdminError(
                    sender, AdminMessages.ADMIN_TEAM_MISSING.replace("%team%", args[0]));
            return true;
        }
        List<Player> onlinePlayers = team.getOnlinePlayers();
        for (Player teamPlayer : onlinePlayers) {
            teamPlayer.performCommand(commands);
        }
        CoreMessages.sendAdminSuccess(
                sender,
                AdminMessages.ADMIN_SUDO_TEAM
                        .replace("%team%", team.getColoredName())
                        .replace("%count%", String.valueOf(onlinePlayers.size())));

        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) {
            List<String> returnList = plugin.getTeamManager().getTeamNameList();
            returnList.add("all");
            return filterStartsWith(returnList, args[0]);
        }
        return Collections.emptyList();
    }
}
