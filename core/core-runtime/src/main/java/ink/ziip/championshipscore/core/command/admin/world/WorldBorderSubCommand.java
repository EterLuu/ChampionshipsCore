package ink.ziip.championshipscore.core.command.admin.world;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

import java.util.*;

public final class WorldBorderSubCommand extends BaseSubCommand {
    public WorldBorderSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "border",
                MessageConfig.codeText("admin.world.command.border.description"),
                MessageConfig.codeText("admin.world.command.border.usage"));
    }

    static GameTypeEnum game(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "bingo" -> GameTypeEnum.Bingo;
            case "minehunt" -> GameTypeEnum.MineHunt;
            default -> null;
        };
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length < 2 || args.length > 7 || game(args[0]) == null) {
            sendUsage(sender);
            return true;
        }
        var type = game(args[0]);
        try {
            var values = Arrays.stream(args, 1, args.length).map(Integer::valueOf).toList();
            plugin.getConfigurationManager().getGamesConfig().updateWorldOptions(type, values);
        } catch (IllegalArgumentException invalid) {
            CoreMessages.sendAdminError(
                    sender, MessageConfig.codeText("admin.world.command.border.invalid"));
            return true;
        } catch (java.io.IOException
                | org.bukkit.configuration.InvalidConfigurationException failure) {
            plugin.getLogger()
                    .log(java.util.logging.Level.WARNING, "World settings save failed", failure);
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_RELOAD_CONFIG_FAILED);
            return true;
        }
        var manager = plugin.getGameManager().getAreaManager(type);
        if (manager != null) manager.refreshMapInstances(args[0].toLowerCase(Locale.ROOT));
        CoreMessages.sendAdminSuccess(
                sender,
                MessageConfig.codeText("admin.world.command.border.saved")
                        .replace("%game%", type.configurationName()));
        return true;
    }

    @Override
    public List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) return complete(List.of("bingo", "minehunt"), args[0]);
        if (args.length < 2 || args.length > 7 || game(args[0]) == null) return List.of();
        var settings = plugin.getConfigurationManager().getGamesConfig().snapshot();
        var spec =
                game(args[0]) == GameTypeEnum.MineHunt
                        ? settings.mineHunt().borders()
                        : settings.bingo().borders();
        var values =
                ink.ziip.championshipscore.platform.bukkit.world.generation.WorldBorderConfig
                        .values(spec);
        return complete(
                List.of(Integer.toString(values.get(args.length - 2))), args[args.length - 1]);
    }
}
