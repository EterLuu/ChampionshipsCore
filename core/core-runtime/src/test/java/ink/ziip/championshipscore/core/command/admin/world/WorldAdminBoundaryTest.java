package ink.ziip.championshipscore.core.command.admin.world;

import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.world.WorldManager;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

@ExtendWith(ConfigurationStateExtension.class)
class WorldAdminBoundaryTest {
    @Test
    void bothCommandsRejectUnsafeNamesBeforeWorldLookup() {
        var plugin = mock(RuntimePlugin.class);
        var worlds = new WorldManager(plugin);
        when(plugin.getWorldManager()).thenReturn(worlds);
        var player = mock(Player.class);
        var command = mock(Command.class);
        var delete = new WorldDeleteSubCommand(plugin);
        var unload = new WorldUnloadSubCommand(plugin);
        try (var bukkit = mockStatic(Bukkit.class)) {
            for (String name : List.of("../plugins", "a/b", "a b", "edit_map", "rt_a", "run_b")) {
                delete.onCommand(player, command, "cc", new String[] {name, "confirm"});
                unload.onCommand(player, command, "cc", new String[] {name});
            }
            bukkit.verify(() -> Bukkit.getWorld(anyString()), never());
        }
    }

    @Test
    void confirmationRechecksOwnershipBeforeAnyFurtherLookup(@TempDir Path root) throws Exception {
        var plugin = mock(RuntimePlugin.class);
        var worlds = mock(WorldManager.class);
        when(plugin.getWorldManager()).thenReturn(worlds);
        when(plugin.getGameManager()).thenReturn(mock(GameManager.class));
        when(worlds.getWorldFolder("arena"))
                .thenReturn(Files.createDirectory(root.resolve("arena")).toFile());
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var command = mock(Command.class);
        var delete = new WorldDeleteSubCommand(plugin);
        AdminMessages.ADMIN_WORLD_DELETE_CONFIRM = "%command%";
        AdminMessages.ADMIN_WORLD_DELETE_COMMAND = "%world%";
        try (var bukkit = mockStatic(Bukkit.class)) {
            delete.onCommand(player, command, "cc", new String[] {"arena"});
            when(worlds.isVirtualizationOwned("arena")).thenReturn(true);
            delete.onCommand(player, command, "cc", new String[] {"arena", "confirm"});
            bukkit.verify(() -> Bukkit.getWorld("arena"), times(1));
            verify(worlds, times(1)).getWorldFolder("arena");
            verify(worlds, never()).deleteWorldFiles(any());
        }
    }
}
