package ink.ziip.championshipscore.command.admin.vote;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.command.BaseSubCommand;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

public class AdminVoteEndSubCommand extends BaseSubCommand {
    public AdminVoteEndSubCommand(CorePlugin plugin) {
        super(
                plugin,
                "end",
                MessageConfig.codeText("admin-vote-end-sub-command.constructor-1"),
                "/cc admin vote end");
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 0) {
            sendUsage(sender);
            return true;
        }
        plugin.getVoteManager().endVote();
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        return Collections.emptyList();
    }
}
