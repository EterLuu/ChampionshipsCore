package ink.ziip.championshipscore.core.command;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

public class SpawnSubCommand extends BaseSubCommand {
    public SpawnSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "spawn",
                MessageConfig.codeText("server.command.spawn.description"),
                "/cc spawn",
                PLAYER_PERMISSION);
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 0) {
            sendUsage(sender);
            return true;
        }
        if (!(sender instanceof Player player)) {
            CoreMessages.sendAdminError(sender, AdminMessages.COMMAND_PLAYER_ONLY);
            return true;
        }
        if (plugin.getGameManager().getBasePlayerArea(player.getUniqueId()) != null
                || plugin.getGameManager().getPlayerSpectatorStatus(player.getUniqueId()) != null) {
            player.sendMessage(
                    LegacyText.translateColorCodes(AdminMessages.SPAWN_IN_GAME_OR_SPECTATING));
            return true;
        }
        Location lobby = CCConfig.lobbyLocation();
        if (lobby == null || lobby.getWorld() == null) {
            CoreMessages.sendAdminError(sender, AdminMessages.SPAWN_MISSING);
            return true;
        }
        player.teleport(TeleportPositions.getScatteredLobbyLocation(lobby, player));

        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        return Collections.emptyList();
    }
}
