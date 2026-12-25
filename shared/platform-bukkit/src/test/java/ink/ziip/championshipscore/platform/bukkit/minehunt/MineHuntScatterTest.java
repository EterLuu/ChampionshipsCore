package ink.ziip.championshipscore.platform.bukkit.minehunt;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.UUID;

class MineHuntScatterTest {
    @Test
    void cancelledRedirectedAndStalePlacementsLeavePlayerUntouched() {
        var plugin = mock(Plugin.class, RETURNS_DEEP_STUBS);
        var world = mock(World.class, RETURNS_DEEP_STUBS);
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.isOnline()).thenReturn(true);
        when(player.getHealth()).thenReturn(20d);
        when(plugin.getServer().getPlayer(id)).thenReturn(player);
        when(player.getWorld()).thenReturn(mock(World.class));
        var scatter = new MineHuntScatter(plugin, world, null, ignored -> true);
        assertFalse(scatter.finishPlacement(id, player, false));
        assertFalse(scatter.finishPlacement(id, player, true));
        when(player.getWorld()).thenReturn(world);
        when(plugin.getServer().getPlayer(id)).thenReturn(mock(Player.class));
        assertFalse(scatter.finishPlacement(id, player, true));
        verify(player, never()).getInventory();
        verify(player, never()).setGameMode(any());
        verify(player, never()).setHealth(anyDouble());
        assertNull(scatter.placedSpawn(id));
    }
}
