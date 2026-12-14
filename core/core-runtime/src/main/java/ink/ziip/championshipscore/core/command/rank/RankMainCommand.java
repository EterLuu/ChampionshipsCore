package ink.ziip.championshipscore.core.command.rank;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;

public class RankMainCommand extends BaseMainCommand {
    public RankMainCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "rank",
                MessageConfig.codeText("rank-main-command.constructor-1"),
                PLAYER_PERMISSION);
        addSubCommand(new PlayerBoardSubCommand(plugin));
        addSubCommand(new TeamBoardSubCommand(plugin));
        addSubCommand(new GameWeightInfoSubCommand(plugin));
        addSubCommand(new RankRecapSubCommand(plugin));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length < 1) {
            if (!(sender instanceof Player player)) {
                sendHelp(sender, false);
                return true;
            }
            ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
            if (championshipTeam != null) {
                RankManager rankManager = plugin.getRankManager();
                double playerPoints = rankManager.getPlayerPoints(player);
                int playerRank = rankManager.getPlayerRank(player);
                double teamPoints = rankManager.getPlayerTeamPoints(player);
                int teamRank = rankManager.getPlayerTeamRank(player);
                String message =
                        ScoreMessages.RANK_RANK_INFO
                                .replace("%player_point%", LegacyText.formatPoints(playerPoints))
                                .replace("%player_rank%", String.valueOf(playerRank))
                                .replace("%team_point%", LegacyText.formatPoints(teamPoints))
                                .replace("%team_rank%", String.valueOf(teamRank));
                sender.sendMessage(message);
            } else {
                sender.sendMessage(ScoreMessages.RANK_NOT_PLAYER);
            }
            return true;
        }

        BaseMainCommand subCommand = findSubCommand(args[0]);
        if (subCommand != null) {
            return subCommand.onCommand(
                    sender, command, label, Arrays.copyOfRange(args, 1, args.length));
        }

        sendHelp(sender, false);
        return true;
    }
}
