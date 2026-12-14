package ink.ziip.championshipscore.core.command.team;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;

import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public class TeamTeleportationSubCommand extends BaseSubCommand {
    public TeamTeleportationSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "tphere",
                MessageConfig.codeText("team-teleportation-sub-command.constructor-1"),
                MessageConfig.codeText("team-teleportation-sub-command.constructor-2"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 1 || !(sender instanceof Player player)) {
            sendUsage(sender);
            return true;
        }

        Location location = player.getLocation();

        if (args[0].equalsIgnoreCase("all")) {
            for (ChampionshipTeam championshipTeam : plugin.getTeamManager().getTeamList()) {
                championshipTeam.teleportAllPlayers(location);
            }
            return true;
        }

        ChampionshipTeam team = plugin.getTeamManager().getTeam(args[0]);
        if (team == null) {
            CoreMessages.sendAdminError(
                    sender, AdminMessages.ADMIN_TEAM_MISSING.replace("%team%", args[0]));
            return true;
        }
        for (Player teamPlayer : team.getOnlinePlayers()) {
            teamPlayer.teleport(location);
        }

        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length < 1) return java.util.Collections.emptyList();
        List<String> candidates =
                new java.util.ArrayList<>(plugin.getTeamManager().getTeamNameList());
        candidates.add("all");
        return filterStartsWith(candidates, args[args.length - 1]);
    }
}
