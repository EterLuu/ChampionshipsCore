package ink.ziip.championshipscore.core.command;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public class VoteSubCommand extends BaseSubCommand {
    public VoteSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "vote",
                MessageConfig.codeText("server.command.vote.description"),
                MessageConfig.codeText("server.command.vote.usage"),
                PLAYER_PERMISSION);
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            CoreMessages.sendAdminError(sender, AdminMessages.COMMAND_PLAYER_ONLY);
            return true;
        }
        if (args.length > 1) {
            sendUsage(sender);
            return true;
        }
        if (args.length == 0) {
            plugin.getVoteManager().openVoteMenu(player);
            return true;
        }
        if (args.length == 1) {
            GameTypeEnum gameTypeEnum = GameTypeEnum.fromCommand(args[0]);
            if (gameTypeEnum == null) {
                sender.sendMessage(DailyMessages.VOTE_VOTE_FAILED_NOT_GAME);
                return true;
            }

            if (player.hasPermission(MainCommand.ADMIN_PERMISSION)) {
                player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_ADMIN);
                return true;
            }
            plugin.getVoteManager().vote(player, gameTypeEnum);
        }

        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        List<String> returnList = new ArrayList<>();
        if (args.length == 1) {
            for (GameTypeEnum gameTypeEnum : plugin.getVoteManager().ballotPoolGames()) {
                if (plugin.getVoteManager().canVoteFor(gameTypeEnum)) {
                    returnList.add(gameTypeEnum.commandName());
                }
            }
        }
        return filterStartsWith(returnList, args.length == 1 ? args[0] : "");
    }
}
