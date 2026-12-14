package ink.ziip.championshipscore.command.finale;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.spi.FinaleGameAdapter;
import ink.ziip.championshipscore.command.BaseSubCommand;
import ink.ziip.championshipscore.configuration.config.message.EventMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class DodgeboltEliminateSubCommand extends BaseSubCommand {
    DodgeboltEliminateSubCommand(CorePlugin plugin) {
        super(
                plugin,
                "eliminate",
                MessageConfig.codeText("dodgebolt-eliminate-sub-command.constructor-1"),
                MessageConfig.codeText("dodgebolt-eliminate-sub-command.constructor-2"));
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
        Player player = Bukkit.getPlayerExact(args[1]);
        if (!(area instanceof FinaleGameAdapter finale)
                || player == null
                || !finale.eliminate(player, false))
            CoreMessages.sendAdminError(sender, EventMessages.FINALE_DODGEBOLT_ELIMINATION_INVALID);
        else
            CoreMessages.sendAdminSuccess(
                    sender,
                    EventMessages.FINALE_DODGEBOLT_ELIMINATED.replace(
                            "%player%", player.getName()));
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
        if (args.length == 2) {
            List<String> names = new ArrayList<>();
            for (Player player : Bukkit.getOnlinePlayers()) names.add(player.getName());
            return filterStartsWith(names, args[1]);
        }
        return Collections.emptyList();
    }
}
