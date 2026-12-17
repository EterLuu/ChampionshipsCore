package ink.ziip.championshipscore.core.command.finale;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleArena;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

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
    DodgeboltEliminateSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "eliminate",
                MessageConfig.codeText("event.finale.command.dodgebolt.eliminate-description"),
                MessageConfig.codeText("event.finale.command.dodgebolt.eliminate-usage"));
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
        if (!(area instanceof FinaleArena finale)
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
                                    ink.ziip.championshipscore.spi.game.GameTypeEnum.Dodgebolt)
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
