package ink.ziip.championshipscore.command.finale;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.finale.FinaleGameDefinition;
import ink.ziip.championshipscore.api.finale.FinaleRoster;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.EventMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

final class FinaleDirectStartSubCommand extends BaseFinaleStartSubCommand {
    FinaleDirectStartSubCommand(CorePlugin plugin, FinaleGameDefinition definition) {
        super(
                plugin,
                definition,
                "start-direct",
                MessageConfig.codeText("finale-direct-start-sub-command.constructor-1"),
                MessageConfig.codeText(
                        "finale-direct-start-sub-command.constructor-2",
                        definition.commandName(),
                        (definition.supportsPartialRoster() ? " [--force]" : "")));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        boolean force = args.length == 4 && args[3].equalsIgnoreCase("--force");
        if ((args.length != 3 && args.length != 4)
                || (args.length == 4 && (!force || !definition.supportsPartialRoster()))) {
            sendUsage(sender);
            return true;
        }
        ChampionshipTeam right = plugin.getTeamManager().getTeam(args[1]);
        ChampionshipTeam left = plugin.getTeamManager().getTeam(args[2]);
        if (right == null || left == null || right.equals(left)) {
            CoreMessages.sendAdminError(sender, EventMessages.FINALE_DIRECT_START_INVALID);
            return true;
        }

        String attendance =
                FinaleRoster.capture(definition.gameType(), right, left, force).failure();
        if (attendance != null) {
            CoreMessages.sendAdminError(sender, attendance);
            return true;
        }

        ChampionshipTeam higher = null;
        if (definition.gameType() == GameTypeEnum.Dodgebolt) {
            if (plugin.getGameManager()
                            .getAreaManager(
                                    ink.ziip.championshipscore.api.game.model.GameTypeEnum
                                            .Dodgebolt)
                            .getArea(args[0])
                    == null) {
                CoreMessages.sendAdminError(sender, EventMessages.FINALE_DIRECT_START_INVALID);
                return true;
            }
            higher =
                    plugin.getRankManager().getCachedTeamPoints(right)
                                    >= plugin.getRankManager().getCachedTeamPoints(left)
                            ? right
                            : left;
        }
        boolean started =
                plugin.getGameManager()
                        .admission()
                        .startFinale(
                                definition.gameType(),
                                args[0],
                                right,
                                left,
                                higher,
                                false,
                                force,
                                ink.ziip.championshipscore.api.game.model.GameRunMode.GAME);
        if (started) {
            CoreMessages.sendAdminSuccess(
                    sender,
                    (force
                                    ? EventMessages.FINALE_DIRECT_START_STARTED_FORCED
                                    : EventMessages.FINALE_DIRECT_START_STARTED)
                            .replace("%game%", definition.gameType().toString()));
        } else {
            CoreMessages.sendAdminError(
                    sender,
                    force
                            ? EventMessages.FINALE_DIRECT_START_FORCED_FAILED
                            : EventMessages.FINALE_DIRECT_START_FAILED);
        }
        return true;
    }
}
