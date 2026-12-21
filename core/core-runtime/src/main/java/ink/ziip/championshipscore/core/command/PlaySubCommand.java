package ink.ziip.championshipscore.core.command;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class PlaySubCommand extends BaseSubCommand {
    public PlaySubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "play",
                MessageConfig.codeText("daily.queue.command.description"),
                "/cc play [join <game>|leave|leaderboard]",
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
        if (args.length == 2 && args[0].equalsIgnoreCase("join")) {
            var game = GameTypeEnum.fromCommand(args[1]);
            if (game == null)
                CoreMessages.sendAdminError(sender, AdminMessages.COMMAND_UNKNOWN_GAME);
            else plugin.getDailyManager().selectGame(player, game);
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
        if (args.length == 2 && args[0].equalsIgnoreCase("join"))
            return complete(
                    plugin.getDailyManager().enabledGames().stream()
                            .map(GameTypeEnum::commandName)
                            .toList(),
                    args[1]);
        return args.length == 1
                ? complete(List.of("join", "leave", "leaderboard"), args[0])
                : List.of();
    }
}
