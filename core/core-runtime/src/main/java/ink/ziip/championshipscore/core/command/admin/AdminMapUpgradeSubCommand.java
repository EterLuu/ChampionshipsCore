package ink.ziip.championshipscore.core.command.admin;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

import org.bukkit.command.*;

import java.util.*;

final class AdminMapUpgradeSubCommand extends BaseSubCommand {
    private static final List<String> MODES = List.of("--status", "--audit");

    AdminMapUpgradeSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "map-upgrade",
                MessageConfig.codeText("admin.command.map-upgrade.description"),
                MessageConfig.codeText("admin.command.map-upgrade.usage"),
                ADMIN_PERMISSION);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)
                || !sender.hasPermission(ADMIN_PERMISSION)
                || args.length < 1
                || args.length > 2
                || args.length == 2 && !MODES.contains(args[1])) {
            sendUsage(sender);
            return true;
        }
        boolean flag = MODES.contains(args[0]);
        if (flag && args.length > 1) {
            sendUsage(sender);
            return true;
        }
        plugin.getPrepareSessionManager()
                .upgradeMaps(
                        sender,
                        flag ? "all" : args[0].toLowerCase(Locale.ROOT),
                        flag ? args[0] : args.length == 2 ? args[1] : "publish");
        return true;
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) return List.of();
        return switch (args.length) {
            case 1 ->
                    complete(
                            List.of(
                                    "all",
                                    "tier1",
                                    "tier2",
                                    "tier3",
                                    "tgttos-tier2a",
                                    "test_kitchen",
                                    "cod",
                                    "industry",
                                    "badlands",
                                    "cliff",
                                    "boat",
                                    "trial_zone",
                                    "trial_6",
                                    "skywars_16",
                                    "--audit",
                                    "--status"),
                            args[0]);
            case 2 -> complete(MODES, args[1]);
            default -> List.of();
        };
    }
}
