package ink.ziip.championshipscore.core.command.finale;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameDefinition;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

final class FinaleStartSubCommand extends BaseFinaleStartSubCommand {
    FinaleStartSubCommand(RuntimePlugin plugin, FinaleGameDefinition definition) {
        super(
                plugin,
                definition,
                "start",
                MessageConfig.codeText("finale-start-sub-command.constructor-1"),
                MessageConfig.codeText(
                        "finale-start-sub-command.constructor-2",
                        definition.commandName(),
                        (definition.supportsPartialRoster() ? " [--force]" : "")));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        boolean force = args.length > 0 && args[args.length - 1].equalsIgnoreCase("--force");
        if (force && !definition.supportsPartialRoster()) {
            sendUsage(sender);
            return true;
        }
        int optionCount = args.length - (force ? 1 : 0);
        if (optionCount != 1 && optionCount != 3) {
            sendUsage(sender);
            return true;
        }

        String area = args[0];
        ChampionshipTeam right = optionCount == 3 ? plugin.getTeamManager().getTeam(args[1]) : null;
        ChampionshipTeam left = optionCount == 3 ? plugin.getTeamManager().getTeam(args[2]) : null;
        if (optionCount == 3 && (right == null || left == null || right.equals(left))) {
            CoreMessages.sendAdminError(sender, EventMessages.FINALE_START_TEAM_REQUIRED);
            return true;
        }
        plugin.getScheduleManager()
                .requestFinale(definition.gameType(), area, right, left, sender, force);
        return true;
    }
}
