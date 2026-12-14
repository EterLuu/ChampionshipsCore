package ink.ziip.championshipscore.core.command.admin.world;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.WorldManager;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

public class WorldCreateSubCommand extends BaseSubCommand {

    public WorldCreateSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "create",
                MessageConfig.codeText("world-create-sub-command.constructor-1"),
                MessageConfig.codeText("world-create-sub-command.constructor-2"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length < 1 || args.length > 2) {
            sendUsage(sender);
            return true;
        }

        String worldName = args[0];
        if (!WorldManager.isValidWorldName(worldName) || EphemeralWorldClone.reserved(worldName)) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_INVALID_NAME);
            return true;
        }
        if (Bukkit.getWorld(worldName) != null) {
            CoreMessages.sendAdminInfo(
                    sender, AdminMessages.ADMIN_WORLD_ALREADY_LOADED.replace("%world%", worldName));
            return true;
        }

        World.Environment environment =
                args.length == 2
                        ? WorldManager.parseEnvironment(args[1])
                        : World.Environment.NORMAL;
        if (environment == null) {
            sendUsage(sender);
            return true;
        }

        WorldManager worldManager = plugin.getWorldManager();
        World.Environment bingoEnvironment = WorldManager.getBingoEnvironment(worldName);
        if (bingoEnvironment != null && args.length == 2 && environment != bingoEnvironment) {
            CoreMessages.sendAdminError(
                    sender,
                    AdminMessages.ADMIN_WORLD_BINGO_ENVIRONMENT_REQUIRED
                            .replace("%world%", worldName)
                            .replace("%environment%", bingoEnvironment.name().toLowerCase()));
            return true;
        }

        boolean existed = worldManager.getWorldFolder(worldName).isDirectory();
        boolean loaded =
                bingoEnvironment == null
                        ? worldManager.loadWorld(worldName, environment, false)
                        : worldManager.loadBingoWorld(worldName, bingoEnvironment);
        if (!loaded) {
            CoreMessages.sendAdminError(
                    sender, AdminMessages.ADMIN_WORLD_LOAD_FAILED.replace("%world%", worldName));
            return true;
        }

        CoreMessages.sendAdminSuccess(
                sender,
                AdminMessages.ADMIN_WORLD_CREATED
                        .replace(
                                "%action%",
                                existed
                                        ? AdminMessages.ADMIN_WORLD_ACTION_LOADED
                                        : AdminMessages.ADMIN_WORLD_ACTION_CREATED)
                        .replace("%world%", worldName)
                        .replace(
                                "%environment%",
                                (bingoEnvironment == null ? environment : bingoEnvironment)
                                        .name()
                                        .toLowerCase()));
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) {
            List<String> worlds = plugin.getWorldManager().getStoredWorldNames();
            worlds.removeIf(name -> Bukkit.getWorld(name) != null);
            return filterStartsWith(worlds, args[0]);
        }
        if (args.length == 2) return filterStartsWith(WorldManager.ENVIRONMENTS, args[1]);
        return Collections.emptyList();
    }
}
