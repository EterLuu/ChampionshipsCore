package ink.ziip.championshipscore.core.command.admin.world;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.WorldManager;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

public class WorldUnloadSubCommand extends BaseSubCommand {
    public WorldUnloadSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "unload",
                MessageConfig.codeText("admin.world.command.unload.description"),
                MessageConfig.codeText("admin.world.command.unload.usage"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 1) {
            sendUsage(sender);
            return true;
        }

        String worldName = args[0];
        if (!WorldManager.isValidWorldName(worldName)
                || plugin.getWorldManager().isVirtualizationOwned(worldName)) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_INVALID_NAME);
            return true;
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            CoreMessages.sendAdminError(
                    sender, AdminMessages.ADMIN_WORLD_NOT_LOADED.replace("%world%", args[0]));
            return true;
        }
        if (plugin.getWorldManager().isMainWorld(world)) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_MAIN_PROTECTED_UNLOAD);
            return true;
        }

        int movedPlayers = world.getPlayerCount();
        if (!plugin.getWorldManager().unloadWorld(world.getName(), true)) {
            CoreMessages.sendAdminError(
                    sender,
                    AdminMessages.ADMIN_WORLD_UNLOAD_FAILED.replace("%world%", world.getName()));
            return true;
        }

        CoreMessages.sendAdminSuccess(
                sender,
                AdminMessages.ADMIN_WORLD_UNLOADED
                        .replace("%world%", world.getName())
                        .replace(
                                "%moved%",
                                movedPlayers == 0
                                        ? ""
                                        : AdminMessages.ADMIN_WORLD_MOVED_PLAYERS.replace(
                                                "%count%", String.valueOf(movedPlayers))));
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) {
            List<String> worlds = plugin.getWorldManager().getLoadedWorldNames();
            worlds.removeIf(
                    name -> {
                        if (!WorldManager.isValidWorldName(name)
                                || plugin.getWorldManager().isVirtualizationOwned(name))
                            return true;
                        World world = Bukkit.getWorld(name);
                        return world == null || plugin.getWorldManager().isMainWorld(world);
                    });
            return filterStartsWith(worlds, args[0]);
        }
        return Collections.emptyList();
    }
}
