package ink.ziip.championshipscore.command.finale;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.spi.FinaleGameAdapter;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.command.BaseSubCommand;
import ink.ziip.championshipscore.configuration.config.message.EventMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

final class DodgeboltForceWinSubCommand extends BaseSubCommand {
    DodgeboltForceWinSubCommand(CorePlugin plugin) {
        super(
                plugin,
                "force-win",
                MessageConfig.codeText("dodgebolt-force-win-sub-command.constructor-1"),
                MessageConfig.codeText("dodgebolt-force-win-sub-command.constructor-2"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 2) {
            sendUsage(sender);
            return true;
        }
        var area = plugin.getGameManager().getAreaManager(GameTypeEnum.Dodgebolt).getArea(args[0]);
        ChampionshipTeam team = plugin.getTeamManager().getTeam(args[1]);
        if (!(area instanceof FinaleGameAdapter finale)
                || team == null
                || !finale.forceChampion(team))
            CoreMessages.sendAdminError(sender, EventMessages.FINALE_DODGEBOLT_FORCE_WIN_INVALID);
        else
            CoreMessages.sendAdminSuccess(
                    sender,
                    EventMessages.FINALE_DODGEBOLT_FORCE_WIN_SET.replace(
                            "%team%", team.getColoredName()));
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1)
            return filterStartsWith(
                    plugin.getGameManager()
                            .getAreaManager(
                                    ink.ziip.championshipscore.api.game.model.GameTypeEnum
                                            .Dodgebolt)
                            .getAreaNameList(),
                    args[0]);
        if (args.length == 2)
            return filterStartsWith(plugin.getTeamManager().getTeamNameList(), args[1]);
        return Collections.emptyList();
    }
}
