package ink.ziip.championshipscore.worker.command;

import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.worker.session.WorkerMatchRegistry;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Worker-side bridge for daily play leave, spectator leave, and admin match stop. */
public final class WorkerPlayCommand implements TabExecutor {
    private final WorkerMatchRegistry registry;

    public WorkerPlayCommand(WorkerMatchRegistry registry) {
        this.registry = registry;
    }

    private static final List<String> SLOTS =
            Arrays.stream(GameType.values()).map(GameType::slotId).toList();

    @Override
    public @NotNull List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 0) return List.of();
        boolean admin = sender.hasPermission("cc.admin");
        var choices = new ArrayList<String>();
        if (args.length == 1) {
            if (sender instanceof Player) choices.addAll(List.of("play", "spectate"));
            if (admin) choices.addAll(List.of("game", "world"));
        } else if (args.length == 2) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "play", "spectate" -> {
                    if (sender instanceof Player) choices.add("leave");
                }
                case "game" -> {
                    if (admin) choices.add("stop");
                }
                case "world" -> {
                    if (admin) choices.add("reload");
                }
            }
        } else if (admin && args[0].equalsIgnoreCase("game") && args[1].equalsIgnoreCase("stop")) {
            if (args.length == 3) {
                choices.addAll(SLOTS);
                choices.add("--confirm");
            } else if (args.length == 4 && SLOTS.contains(args[2].toLowerCase(Locale.ROOT))) {
                choices.add("--confirm");
            }
        }
        var prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return choices.stream().filter(candidate -> candidate.startsWith(prefix)).toList();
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
                registry.requestAdminStop(sender, args[2].toLowerCase(Locale.ROOT));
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
