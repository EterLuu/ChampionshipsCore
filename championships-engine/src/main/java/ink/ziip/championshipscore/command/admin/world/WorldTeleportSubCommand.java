package ink.ziip.championshipscore.command.admin.world;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.command.BaseSubCommand;
import ink.ziip.championshipscore.configuration.config.message.AdminMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

public class WorldTeleportSubCommand extends BaseSubCommand {
    public WorldTeleportSubCommand(CorePlugin plugin) {
        super(
                plugin,
                "teleport",
                MessageConfig.codeText("world-teleport-sub-command.constructor-1"),
                MessageConfig.codeText("world-teleport-sub-command.constructor-2"));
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
        if (!(sender instanceof Player player)) {
            CoreMessages.sendAdminError(sender, AdminMessages.COMMAND_PLAYER_ONLY);
            return true;
        }

        World world = Bukkit.getWorld(args[0]);
        if (world == null) {
            CoreMessages.sendAdminError(
                    sender,
                    AdminMessages.ADMIN_WORLD_NOT_LOADED_CREATE.replace("%world%", args[0]));
            return true;
        }

        Location target = plugin.getGameManager().getMapTeleportLocation(world.getName());
        if (target == null) target = world.getSpawnLocation();
        if (!player.teleport(target)) {
            CoreMessages.sendAdminError(
                    sender,
                    AdminMessages.ADMIN_WORLD_TELEPORT_FAILED.replace("%world%", world.getName()));
            return true;
        }
        player.setGameMode(org.bukkit.GameMode.CREATIVE);
        player.setAllowFlight(true);
        player.setFlying(true);
        CoreMessages.sendAdminSuccess(
                sender, AdminMessages.ADMIN_WORLD_TELEPORTED.replace("%world%", world.getName()));
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1)
            return filterStartsWith(plugin.getWorldManager().getLoadedWorldNames(), args[0]);
        return Collections.emptyList();
    }
}
