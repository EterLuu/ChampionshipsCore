package ink.ziip.championshipscore.command;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.configuration.config.message.AdminMessages;
import ink.ziip.championshipscore.configuration.config.message.DailyMessages;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class PlaySubCommand extends BaseSubCommand {
    public PlaySubCommand(CorePlugin plugin) {
        super(
                plugin,
                "play",
                MessageConfig.codeText("play-sub-command.constructor-1"),
                "/cc play [leave|leaderboard]",
                PLAYER_PERMISSION);
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            CoreMessages.sendAdminError(sender, AdminMessages.COMMAND_PLAYER_ONLY);
            return true;
        }
        if (args.length == 0) {
            plugin.getDailyManager().display().openMenu(player);
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("leave")) {
            var playerId = player.getUniqueId();
            if (plugin.getDailyManager().leavePlay(playerId)) return true;
            var games = plugin.getGameManager();
            var spectating = games.getPlayerSpectatorStatus(playerId);
            if (spectating != null
                    && spectating.getRunMode() == GameRunMode.DAILY
                    && games.leaveSpectating(player)) {
                player.sendMessage(GameMessages.SPECTATOR_LEAVING_AREA);
                return true;
            }
            var match = spectating != null ? spectating : games.getBasePlayerArea(playerId);
            String message =
                    match != null && match.getRunMode() != GameRunMode.DAILY
                            ? DailyMessages.DAILY_LEAVE_DAILY_ONLY
                            : DailyMessages.DAILY_NOT_IN_PLAY;
            player.sendMessage(LegacyText.translateColorCodes(CoreMessages.dailyMessage(message)));
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("leaderboard")) {
            plugin.getDailyManager().display().openLeaderboard(player);
            return true;
        }
        sendUsage(sender);
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        return args.length == 1 ? complete(List.of("leave", "leaderboard"), args[0]) : List.of();
    }
}
