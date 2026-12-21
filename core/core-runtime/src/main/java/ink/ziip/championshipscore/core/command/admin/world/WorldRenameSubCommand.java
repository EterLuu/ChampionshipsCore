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

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class WorldRenameSubCommand extends BaseSubCommand {

    public WorldRenameSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "rename",
                MessageConfig.codeText("admin.world.command.rename.description"),
                MessageConfig.codeText("admin.world.command.rename.usage"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length < 2 || args.length > 3) {
            sendUsage(sender);
            return true;
        }

        String oldWorldName = args[0];
        String newWorldName = args[1];
        WorldManager worldManager = plugin.getWorldManager();
        if (EphemeralWorldClone.reserved(oldWorldName)
                || WorldManager.isManagedWorldName(newWorldName)
                || EphemeralWorldClone.reserved(newWorldName)
                || !WorldManager.isValidWorldName(oldWorldName)
                || !WorldManager.isValidWorldName(newWorldName)) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_INVALID_NAME);
            return true;
        }
        if (oldWorldName.equalsIgnoreCase(newWorldName)) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_SAME_NAME);
            return true;
        }
        if (Bukkit.getWorld(newWorldName) != null
                || worldManager.getWorldFolder(newWorldName).exists()) {
            CoreMessages.sendAdminError(
                    sender,
                    AdminMessages.ADMIN_WORLD_TARGET_EXISTS.replace("%world%", newWorldName));
            return true;
        }

        World oldWorld = Bukkit.getWorld(oldWorldName);
        File oldFolder = worldManager.getWorldFolder(oldWorldName);
        if (oldWorld == null && !oldFolder.isDirectory()) {
            CoreMessages.sendAdminError(
                    sender, AdminMessages.ADMIN_WORLD_MISSING.replace("%world%", oldWorldName));
            return true;
        }
        if ((oldWorld != null && worldManager.isMainWorld(oldWorld))
                || oldWorldName.equals(
                        worldManager.getMainWorld() == null
                                ? ""
                                : worldManager.getMainWorld().getName())) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_MAIN_PROTECTED_RENAME);
            return true;
        }
        if (WorldManager.isManagedWorldName(oldWorldName)) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_MANAGED_PROTECTED_RENAME);
            return true;
        }
        if (plugin.getPrepareSessionManager().hasActiveSessions()) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_PREPARE_ACTIVE_RENAME);
            return true;
        }

        World.Environment requestedEnvironment =
                args.length == 3 ? WorldManager.parseEnvironment(args[2]) : null;
        if (args.length == 3 && requestedEnvironment == null) {
            sendUsage(sender);
            return true;
        }
        if (oldWorld == null) {
            if (requestedEnvironment == null) {
                CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_ENVIRONMENT_REQUIRED);
                return true;
            }
            if (!worldManager.loadWorld(oldWorldName, requestedEnvironment, false)) {
                CoreMessages.sendAdminError(
                        sender,
                        AdminMessages.ADMIN_WORLD_LOAD_FAILED.replace("%world%", oldWorldName));
                return true;
            }
            oldWorld = Bukkit.getWorld(oldWorldName);
            if (oldWorld == null) {
                CoreMessages.sendAdminError(
                        sender,
                        AdminMessages.ADMIN_WORLD_LOAD_FAILED_SIMPLE.replace(
                                "%world%", oldWorldName));
                return true;
            }
        } else if (requestedEnvironment != null
                && requestedEnvironment != oldWorld.getEnvironment()) {
            CoreMessages.sendAdminError(
                    sender,
                    AdminMessages.ADMIN_WORLD_ENVIRONMENT_MISMATCH.replace(
                            "%environment%", oldWorld.getEnvironment().name().toLowerCase()));
            return true;
        }

        if (plugin.getGameManager().worldInUse(oldWorldName)) {
            CoreMessages.sendAdminError(
                    sender, AdminMessages.ADMIN_WORLD_GAME_IN_USE.replace("%world%", oldWorldName));
            return true;
        }
        World.Environment environment = oldWorld.getEnvironment();
        int movedPlayers = oldWorld.getPlayerCount();
        if (!worldManager.unloadWorld(oldWorldName, true)) {
            CoreMessages.sendAdminError(
                    sender,
                    AdminMessages.ADMIN_WORLD_UNLOAD_FAILED.replace("%world%", oldWorldName));
            return true;
        }
        if (!worldManager.renameWorldFiles(oldWorldName, newWorldName)) {
            worldManager.loadWorld(oldWorldName, environment, false);
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_DIRECTORY_RENAME_FAILED);
            return true;
        }

        if (!worldManager.loadWorld(newWorldName, environment, false)
                || Bukkit.getWorld(newWorldName) == null) {
            worldManager.unloadWorld(newWorldName, false);
            if (worldManager.getWorldFolder(newWorldName).isDirectory())
                worldManager.renameWorldFiles(newWorldName, oldWorldName);
            worldManager.loadWorld(oldWorldName, environment, false);
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_RENAME_FAILED);
            return true;
        }
        CoreMessages.sendAdminSuccess(
                sender,
                AdminMessages.ADMIN_WORLD_RENAMED
                        .replace("%old%", oldWorldName)
                        .replace("%new%", newWorldName)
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
            List<String> worlds = new ArrayList<>(plugin.getWorldManager().getStoredWorldNames());
            worlds.removeIf(this::isProtectedWorld);
            return filterStartsWith(worlds, args[0]);
        }
        if (args.length == 3) return filterStartsWith(WorldManager.ENVIRONMENTS, args[2]);
        return Collections.emptyList();
    }

    private boolean isProtectedWorld(String name) {
        World main = plugin.getWorldManager().getMainWorld();
        return EphemeralWorldClone.reserved(name)
                || WorldManager.isManagedWorldName(name)
                || (main != null && main.getName().equals(name));
    }
}
