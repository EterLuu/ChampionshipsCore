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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class AdminTeleportationSubCommand extends BaseSubCommand {
    public AdminTeleportationSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "teleport",
                MessageConfig.codeText("admin-teleportation-sub-command.constructor-1"),
                MessageConfig.codeText("admin-teleportation-sub-command.constructor-2"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 1) {
            sendUsage(sender);
            return true;
        }
        if (!(sender instanceof Player player)) {
            CoreMessages.sendAdminError(sender, AdminMessages.COMMAND_PLAYER_ONLY);
            return true;
        }
        int teleported = 0;
        String target = args[0];
        if (target.equalsIgnoreCase("gameplayers")) {
            for (ChampionshipTeam championshipTeam : plugin.getTeamManager().getTeamList()) {
                for (Player teamPlayer : championshipTeam.getOnlinePlayers()) {
                    if (teamPlayer.teleport(player.getLocation())) teleported++;
                }
            }
        } else if (target.equalsIgnoreCase("spectators")) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (plugin.getGameManager()
                        .getSpectatorManager()
                        .isGameSpectator(online.getUniqueId())) {
                    if (online.teleport(player.getLocation())) teleported++;
                }
            }
        } else {
            ChampionshipTeam team = plugin.getTeamManager().getTeam(target);
            if (team == null) {
                CoreMessages.sendAdminError(
                        sender, AdminMessages.ADMIN_TEAM_MISSING.replace("%team%", target));
                return true;
            }
            for (Player teamPlayer : team.getOnlinePlayers()) {
                if (teamPlayer.teleport(player.getLocation())) teleported++;
            }
        }

        CoreMessages.sendAdminSuccess(
                sender,
                AdminMessages.ADMIN_TELEPORTED_PLAYERS.replace(
                        "%count%", String.valueOf(teleported)));

        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) {
            List<String> targets = new ArrayList<>(plugin.getTeamManager().getTeamNameList());
            targets.add("gameplayers");
            targets.add("spectators");
            return filterStartsWith(targets, args[0]);
        }
        return Collections.emptyList();
    }
}
