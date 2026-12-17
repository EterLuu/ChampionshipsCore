package ink.ziip.championshipscore.core.command;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Lets any player view or re-read a game's configured rule sections on demand. */
public class RulesSubCommand extends BaseSubCommand {
    public RulesSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "rules",
                MessageConfig.codeText("server.command.rules.usage"),
                MessageConfig.codeText("server.command.rules.description"),
                PLAYER_PERMISSION);
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length > 1) {
            sendUsage(sender);
            return true;
        }
        GameTypeEnum game;
        if (args.length == 1) {
            game = GameTypeEnum.fromCommand(args[0]);
            if (game == null) {
                sender.sendMessage(
                        LegacyText.component(
                                MessageConfig.codeText("server.command.rules.unknown-game")));
                return true;
            }
        } else {
            game = detectCurrentGame(sender);
            if (game == null) {
                sender.sendMessage(
                        LegacyText.component(
                                MessageConfig.codeText("server.command.rules.no-game")));
                return true;
            }
        }

        List<List<String>> sections =
                plugin.getConfigurationManager().introductions().sections(game);
        if (sections == null || sections.isEmpty()) {
            sender.sendMessage(
                    LegacyText.component(MessageConfig.codeText("server.command.rules.empty")));
            return true;
        }
        sender.sendMessage(
                LegacyText.component(
                        MessageConfig.codeText("server.command.rules.header", game.toString())));
        for (List<String> section : sections) {
            for (String line : section) {
                sender.sendMessage(LegacyText.component(line));
            }
        }
        return true;
    }

    private @Nullable GameTypeEnum detectCurrentGame(CommandSender sender) {
        if (!(sender instanceof Player player)) return null;
        ArenaSlot<?> area = plugin.getGameManager().getBasePlayerArea(player.getUniqueId());
        if (area != null) return area.getGameTypeEnum();
        if (plugin.getGameManager().getSpectatorManager() != null) {
            ArenaSlot<?> spectated =
                    plugin.getGameManager().getSpectatorManager().areaOf(player.getUniqueId());
            if (spectated != null) return spectated.getGameTypeEnum();
        }
        if (plugin.getDailyManager() != null) {
            GameTypeEnum queued = plugin.getDailyManager().queuedGame(player.getUniqueId());
            if (queued != null) return queued;
        }
        return null;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 1) return List.of();
        List<String> names = new ArrayList<>();
        for (GameTypeEnum game : GameTypeEnum.values()) {
            names.add(game.commandName());
        }
        return filterStartsWith(names, args[0]);
    }
}
