package ink.ziip.championshipscore.core.command.admin.world;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class WorldDeleteSubCommand extends BaseSubCommand {
    private static final long CONFIRM_WINDOW_MILLIS = 30_000L;
    private final java.util.Map<java.util.UUID, PendingDelete> pendingDeletes =
            new java.util.concurrent.ConcurrentHashMap<>();

    private record PendingDelete(String worldName, long expiresAt) {}

    public WorldDeleteSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "delete",
                MessageConfig.codeText("admin.world.command.delete.description"),
                MessageConfig.codeText("admin.world.command.delete.usage"));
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
        boolean confirmedArgument = args.length == 2 && "confirm".equalsIgnoreCase(args[1]);
        if (args.length == 2 && !confirmedArgument) {
            sendUsage(sender);
            return true;
        }
        WorldManager worldManager = plugin.getWorldManager();
        if (!WorldManager.isValidWorldName(worldName)) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_INVALID_NAME);
            return true;
        }
        if (worldManager.isVirtualizationOwned(worldName)) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_MANAGED_PROTECTED_DELETE);
            return true;
        }
        World world = Bukkit.getWorld(worldName);
        File worldFolder = worldManager.getWorldFolder(worldName);
        if (Files.isSymbolicLink(worldFolder.toPath())
                || (world == null
                        && !Files.isDirectory(worldFolder.toPath(), LinkOption.NOFOLLOW_LINKS))) {
            CoreMessages.sendAdminError(
                    sender, AdminMessages.ADMIN_WORLD_MISSING.replace("%world%", worldName));
            return true;
        }
        if ((world != null && worldManager.isMainWorld(world)) || isMainWorld(worldName)) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_WORLD_MAIN_PROTECTED_DELETE);
            return true;
        }

        String mapOwner = findMapOwner(worldName);
        if (mapOwner != null) {
            CoreMessages.sendAdminError(
                    sender,
                    AdminMessages.ADMIN_WORLD_MAP_OWNER_PROTECTED
                            .replace("%world%", worldName)
                            .replace("%map%", mapOwner));
            return true;
        }

        if (sender instanceof Player player) {
            PendingDelete pending = pendingDeletes.get(player.getUniqueId());
            boolean confirmed =
                    confirmedArgument
                            && pending != null
                            && pending.worldName().equalsIgnoreCase(worldName)
                            && pending.expiresAt() >= System.currentTimeMillis();
            if (!confirmed) {
                pendingDeletes.put(
                        player.getUniqueId(),
                        new PendingDelete(
                                worldName, System.currentTimeMillis() + CONFIRM_WINDOW_MILLIS));
                CoreMessages.sendAdminError(
                        player,
                        AdminMessages.ADMIN_WORLD_DELETE_CONFIRM
                                .replace("%world%", worldName)
                                .replace(
                                        "%command%",
                                        AdminMessages.ADMIN_WORLD_DELETE_COMMAND.replace(
                                                "%world%", worldName)));
                return true;
            }
            pendingDeletes.remove(player.getUniqueId());
        } else if (!confirmedArgument) {
            sendUsage(sender);
            return true;
        }

        int movedPlayers = world == null ? 0 : world.getPlayerCount();
        if (world != null && !worldManager.unloadWorld(worldName, false)) {
            CoreMessages.sendAdminError(
                    sender, AdminMessages.ADMIN_WORLD_UNLOAD_FAILED.replace("%world%", worldName));
            return true;
        }
        if (worldManager.isVirtualizationOwned(worldName)
                || Bukkit.getWorld(worldName) != null
                || !worldManager.deleteWorldFiles(worldFolder)) {
            CoreMessages.sendAdminError(
                    sender, AdminMessages.ADMIN_WORLD_DELETE_FAILED.replace("%world%", worldName));
            return true;
        }

        CoreMessages.sendAdminSuccess(
                sender,
                AdminMessages.ADMIN_WORLD_DELETED
                        .replace("%world%", worldName)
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
            List<String> worlds = allKnownWorlds();
            return filterStartsWith(worlds, args[0]);
        }
        if (args.length == 2) return filterStartsWith(List.of("confirm"), args[1]);
        return Collections.emptyList();
    }

    private List<String> allKnownWorlds() {
        WorldManager worldManager = plugin.getWorldManager();
        java.util.Set<String> allWorlds = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        allWorlds.addAll(worldManager.getStoredWorldNames());
        Bukkit.getWorlds().forEach(world -> allWorlds.add(world.getName()));
        allWorlds.removeIf(
                name ->
                        !WorldManager.isValidWorldName(name)
                                || worldManager.isVirtualizationOwned(name)
                                || isMainWorld(name));
        return new ArrayList<>(allWorlds);
    }

    private boolean isMainWorld(String name) {
        World main = plugin.getWorldManager().getMainWorld();
        return main != null && main.getName().equalsIgnoreCase(name);
    }

    private @Nullable String findMapOwner(String worldName) {
        for (GameTypeEnum gameType : GameTypeEnum.values()) {
            ArenaSlotManager<?, ?> manager = plugin.getGameManager().getAreaManager(gameType);
            if (manager == null) continue;
            for (ArenaSlot<?> instance : manager.getRuntimeInstances()) {
                if (worldName.equalsIgnoreCase(instance.getWorldName()))
                    return gameType.name() + ":" + instance.getGameConfig().getConfigName();
            }
        }
        return null;
    }
}
