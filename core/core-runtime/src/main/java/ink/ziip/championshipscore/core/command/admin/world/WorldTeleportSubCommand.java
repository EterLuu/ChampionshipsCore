package ink.ziip.championshipscore.core.command.admin.world;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.ArenaLease;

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
    private final java.util.Map<java.util.UUID, ArenaLease> pending = new java.util.HashMap<>();

    public WorldTeleportSubCommand(RuntimePlugin plugin) {
        this(plugin, "teleport");
    }

    public WorldTeleportSubCommand(RuntimePlugin plugin, String name) {
        super(
                plugin,
                name,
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

        var lease = plugin.getWorldManager().virtualization().acquire(List.of(args[0]));
        var id = player.getUniqueId();
        var previous = pending.put(id, lease);
        if (previous != null) previous.close();
        lease.ready()
                .whenComplete(
                        (ignored, error) -> {
                            try (lease) {
                                if (!pending.remove(id, lease)
                                        || !plugin.isEnabled()
                                        || !player.isOnline()
                                        || Bukkit.getPlayer(id) != player
                                        || !player.hasPermission(ADMIN_PERMISSION)) return;
                                teleport(
                                        player,
                                        args[0],
                                        error == null ? Bukkit.getWorld(args[0]) : null);
                            }
                        });
        return true;
    }

    private void teleport(Player player, String name, World world) {
        CommandSender sender = player;
        if (world == null) {
            CoreMessages.sendAdminError(
                    sender, AdminMessages.ADMIN_WORLD_NOT_LOADED_CREATE.replace("%world%", name));
            return;
        }

        Location target = plugin.getGameManager().getMapTeleportLocation(world.getName());
        if (target == null) target = world.getSpawnLocation();
        if (!player.teleport(target)) {
            CoreMessages.sendAdminError(
                    sender,
                    AdminMessages.ADMIN_WORLD_TELEPORT_FAILED.replace("%world%", world.getName()));
            return;
        }
        player.setGameMode(org.bukkit.GameMode.CREATIVE);
        player.setAllowFlight(true);
        player.setFlying(true);
        CoreMessages.sendAdminSuccess(
                sender, AdminMessages.ADMIN_WORLD_TELEPORTED.replace("%world%", world.getName()));
        return;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1)
            return filterStartsWith(
                    java.util.stream.Stream.concat(
                                    plugin.getWorldManager().getLoadedWorldNames().stream(),
                                    plugin.getWorldManager().virtualization().names().stream())
                            .distinct()
                            .sorted()
                            .toList(),
                    args[0]);
        return Collections.emptyList();
    }
}
