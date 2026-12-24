package ink.ziip.championshipscore.core.command.admin;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;

import java.util.List;

final class AdminMatchSubCommand extends BaseSubCommand {
    private static final List<String> OPTIONS =
            List.of("skip-intro", "skip-countdown", "timer", "end-round");

    AdminMatchSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "match",
                MessageConfig.codeText("admin.match.description"),
                "/cc admin match <skip-intro | skip-countdown | timer set <seconds> | end-round"
                        + " --confirm>",
                ADMIN_PERMISSION);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION) || !Bukkit.isPrimaryThread()) return true;
        var request = parse(args);
        if (request == null) {
            sendUsage(sender);
            return true;
        }
        int changed = 0;
        if (request.action.equals("skip-countdown") && plugin.getScheduleManager().skipCountdown())
            changed++;
        else
            for (var area : plugin.getGameManager().getStoppableInstances()) {
                if (area.getRunMode() != GameRunMode.EVENT) continue;
                var run = area.currentRun();
                if (!run.isCurrent()) continue;
                boolean applied =
                        switch (request.action) {
                            case "skip-intro" -> run.skipIntroduction();
                            case "skip-countdown" -> run.skipCountdown();
                            case "timer" -> run.setRemainingSeconds(request.seconds);
                            case "end-round" -> {
                                if (area.getGameStageEnum() != GameStageEnum.PROGRESS
                                        || area.activeSession() == null) yield false;
                                area.endGame();
                                yield true;
                            }
                            default -> false;
                        };
                if (applied) changed++;
            }
        sender.sendMessage(
                changed == 0
                        ? MessageConfig.codeText("admin.match.inactive")
                        : MessageConfig.codeText("admin.match.advanced", changed));
        if (changed > 0)
            plugin.getLogger()
                    .info(
                            "Match control by "
                                    + sender.getName()
                                    + " "
                                    + String.join(" ", args)
                                    + " affected="
                                    + changed);
        return true;
    }

    record Request(String action, int seconds) {}

    static Request parse(String[] args) {
        if (args.length == 1 && (args[0].equals("skip-intro") || args[0].equals("skip-countdown")))
            return new Request(args[0], 0);
        if (args.length == 2 && args[0].equals("end-round") && args[1].equals("--confirm"))
            return new Request(args[0], 0);
        if (args.length == 3 && args[0].equals("timer") && args[1].equals("set")) {
            try {
                int seconds = Integer.parseInt(args[2]);
                if (seconds >= 0) return new Request(args[0], seconds);
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) return complete(OPTIONS, args[0]);
        if (args.length == 2)
            return switch (args[0]) {
                case "timer" -> complete(List.of("set"), args[1]);
                case "end-round" -> complete(List.of("--confirm"), args[1]);
                default -> List.of();
            };
        return List.of();
    }
}
