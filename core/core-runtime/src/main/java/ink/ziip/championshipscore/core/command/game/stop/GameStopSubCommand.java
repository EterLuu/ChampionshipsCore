package ink.ziip.championshipscore.core.command.game.stop;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Ends exactly one active runtime instance without stopping its game schedule or sibling copies.
 */
public final class GameStopSubCommand extends BaseSubCommand {
    public GameStopSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "stop",
                MessageConfig.codeText("games.common.command.stop.description"),
                MessageConfig.codeText("games.common.command.stop.usage"),
                ADMIN_PERMISSION);
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 4 || !args[3].equalsIgnoreCase("--confirm")) {
            sendUsage(sender);
            return true;
        }

        GameTypeEnum game = GameTypeEnum.fromCommand(args[0]);
        if (game == null) {
            CoreMessages.sendAdminError(
                    sender, GameMessages.GAME_STOP_UNKNOWN_GAME.replace("%game%", args[0]));
            return true;
        }

        List<ArenaSlot<?>> mapInstances =
                plugin.getGameManager().getStoppableMapInstances(game, args[1]);
        List<ArenaSlot<?>> tokenMatches =
                mapInstances.stream()
                        .filter(
                                instance ->
                                        plugin.getGameManager()
                                                .getSpectatorInstanceToken(instance)
                                                .equalsIgnoreCase(args[2]))
                        .toList();
        if (tokenMatches.isEmpty()) {
            String available =
                    mapInstances.stream()
                            .map(plugin.getGameManager()::getSpectatorInstanceToken)
                            .distinct()
                            .sorted()
                            .reduce((left, right) -> left + ", " + right)
                            .orElse(
                                    MessageConfig.codeText(
                                            "games.common.command.stop.on-command-1"));
            CoreMessages.sendAdminError(
                    sender,
                    GameMessages.GAME_STOP_INSTANCE_MISSING
                            .replace("%token%", args[2])
                            .replace("%available%", available));
            return true;
        }
        if (tokenMatches.size() > 1) {
            CoreMessages.sendAdminError(sender, GameMessages.GAME_STOP_INSTANCE_AMBIGUOUS);
            return true;
        }
        ArenaSlot<?> target = tokenMatches.getFirst();

        String area = canonicalArea(target);
        String token = plugin.getGameManager().getSpectatorInstanceToken(target);
        String auditReason = "admin-game-stop:" + sender.getName();
        plugin.getLogger()
                .info(
                        LogText.formatGameLog(
                                game,
                                area,
                                target.getGameStageEnum().name(),
                                MessageConfig.codeText("games.common.command.stop.on-command-2"),
                                MessageConfig.codeText(
                                        "games.common.command.stop.on-command-3",
                                        sender.getName(),
                                        token)));
        plugin.getGameManager()
                .stopGameInstance(target, auditReason)
                .whenComplete(
                        (result, failure) ->
                                respondOnMain(sender, game, area, token, result, failure));
        return true;
    }

    private void respondOnMain(
            @NotNull CommandSender sender,
            @NotNull GameTypeEnum game,
            @NotNull String area,
            @NotNull String token,
            @Nullable GameManager.GameStopResult result,
            @Nullable Throwable failure) {
        Runnable response =
                () -> {
                    String target =
                            GameMessages.GAME_STOP_INSTANCE
                                    .replace("%game%", game.commandName())
                                    .replace("%area%", area)
                                    .replace("%token%", token);
                    if (failure != null || result == null) {
                        CoreMessages.sendAdminError(
                                sender,
                                GameMessages.GAME_STOP_EXCEPTION.replace("%instance%", target));
                        if (failure != null)
                            plugin.getLogger()
                                    .warning("game stop failed | " + failure.getMessage());
                        return;
                    }
                    switch (result) {
                        case SETTLEMENT_STARTED ->
                                CoreMessages.sendAdminSuccess(
                                        sender,
                                        GameMessages.GAME_STOP_SETTLED.replace(
                                                "%instance%", target));
                        case PRE_START_ABORTED ->
                                CoreMessages.sendAdminSuccess(
                                        sender,
                                        GameMessages.GAME_STOP_ABORTED.replace(
                                                "%instance%", target));
                        case NOT_ACTIVE ->
                                CoreMessages.sendAdminInfo(
                                        sender,
                                        GameMessages.GAME_STOP_NOT_ACTIVE.replace(
                                                "%instance%", target));
                        case NOT_REGISTERED ->
                                CoreMessages.sendAdminError(
                                        sender,
                                        GameMessages.GAME_STOP_REPLACED.replace(
                                                "%instance%", target));
                        case FAILED ->
                                CoreMessages.sendAdminError(
                                        sender,
                                        GameMessages.GAME_STOP_FAILED.replace(
                                                "%instance%", target));
                    }
                };
        if (Bukkit.isPrimaryThread()) response.run();
        else plugin.getServer().getScheduler().runTask(plugin, response);
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) {
            List<String> games =
                    plugin.getGameManager().getStoppableInstances().stream()
                            .map(ArenaSlot<?>::getGameTypeEnum)
                            .filter(plugin.getGameManager()::isGameEnabled)
                            .distinct()
                            .map(GameTypeEnum::commandName)
                            .toList();
            return complete(games, args[0]);
        }
        GameTypeEnum game = GameTypeEnum.fromCommand(args[0]);
        if (game == null || !plugin.getGameManager().isGameEnabled(game))
            return Collections.emptyList();
        if (args.length == 2) {
            List<String> areas =
                    plugin.getGameManager().getStoppableInstances().stream()
                            .filter(instance -> instance.getGameTypeEnum() == game)
                            .map(GameStopSubCommand::canonicalArea)
                            .filter(Objects::nonNull)
                            .distinct()
                            .toList();
            return complete(areas, args[1]);
        }
        if (args.length == 3) {
            List<String> instances =
                    plugin.getGameManager().getStoppableMapInstances(game, args[1]).stream()
                            .map(plugin.getGameManager()::getSpectatorInstanceToken)
                            .distinct()
                            .toList();
            return complete(instances, args[2]);
        }
        if (args.length == 4) return complete(List.of("--confirm"), args[3]);
        return Collections.emptyList();
    }

    private static @NotNull String canonicalArea(@NotNull ArenaSlot<?> instance) {
        String configName = instance.getGameConfig().getConfigName();
        if (configName != null && !configName.isBlank()) return configName;
        String areaName = instance.getGameConfig().getAreaName();
        return areaName == null || areaName.isBlank() ? "-" : areaName;
    }
}
