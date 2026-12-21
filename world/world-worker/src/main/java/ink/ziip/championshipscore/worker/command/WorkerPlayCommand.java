package ink.ziip.championshipscore.worker.command;

import ink.ziip.championshipscore.worker.session.WorkerMatchRegistry;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/** Worker-side bridge for daily play leave, spectator leave, and admin match stop. */
public final class WorkerPlayCommand implements CommandExecutor {
    private final WorkerMatchRegistry registry;

    public WorkerPlayCommand(WorkerMatchRegistry registry) {
        this.registry = registry;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length >= 2
                && args[0].equalsIgnoreCase("game")
                && args[1].equalsIgnoreCase("stop")) {
            if (!sender.hasPermission("cc.admin")) {
                registry.sendConfiguredMessage(sender, "worker.command.no-permission");
                return true;
            }
            if (args.length == 3 && args[2].equalsIgnoreCase("--confirm")) {
                registry.requestAdminStop(sender);
            } else if (args.length == 4 && args[3].equalsIgnoreCase("--confirm")) {
                registry.requestAdminStop(sender, args[2]);
            } else {
                registry.sendConfiguredMessage(sender, "worker.command.admin-stop-usage");
            }
            return true;
        }
        if (sender instanceof Player player
                && args.length == 2
                && (args[0].equalsIgnoreCase("play") || args[0].equalsIgnoreCase("spectate"))
                && args[1].equalsIgnoreCase("leave")) {
            registry.requestVoluntaryLeave(player, args[0].equalsIgnoreCase("spectate"));
            return true;
        }
        sendHelp(sender);
        return true;
    }

    private void sendHelp(CommandSender sender) {
        WorkerMatchSession session =
                sender instanceof Player player ? registry.session(player.getUniqueId()) : null;
        if (session == null || session.state().terminal()) {
            registry.sendConfiguredMessage(sender, "worker.command.no-active-match");
        } else if (session.eventMode()) {
            registry.sendConfiguredMessage(sender, "worker.command.event-active");
        } else if (session.dailyMode()) {
            registry.sendConfiguredMessage(sender, "worker.command.free-play-help");
        } else {
            registry.sendConfiguredMessage(sender, "worker.play.leave.daily-only");
        }
        if (sender.hasPermission("cc.admin")) {
            registry.sendConfiguredMessage(sender, "worker.command.admin-stop-help");
        }
    }
}
