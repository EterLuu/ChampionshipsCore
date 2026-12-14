package ink.ziip.championshipscore.core.command.admin;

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

import java.util.Collections;
import java.util.List;

/** Read-only visibility diagnostics for live players. */
public final class AdminVisibilitySubCommand extends BaseSubCommand {
    public AdminVisibilitySubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "visibility",
                MessageConfig.codeText("admin-visibility-sub-command.constructor-1"),
                "/cc admin visibility [player]");
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length > 1) {
            sendUsage(sender);
            return true;
        }
        Player target;
        if (args.length == 1) {
            target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                CoreMessages.sendAdminError(
                        sender, AdminMessages.ADMIN_PLAYER_OFFLINE.replace("%player%", args[0]));
                return true;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            sendUsage(sender);
            return true;
        }

        sender.sendMessage(
                AdminMessages.ADMIN_VISIBILITY_HEADER
                        .replace("%player%", target.getName())
                        .replace("%uuid%", String.valueOf(target.getUniqueId())));
        for (String line : plugin.getVisibilityManager().describe(target.getUniqueId()))
            sender.sendMessage(AdminMessages.ADMIN_VISIBILITY_LINE.replace("%line%", line));
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1)
            return complete(
                    Bukkit.getOnlinePlayers().stream().map(Player::getName).sorted().toList(),
                    args[0]);
        return Collections.emptyList();
    }
}
