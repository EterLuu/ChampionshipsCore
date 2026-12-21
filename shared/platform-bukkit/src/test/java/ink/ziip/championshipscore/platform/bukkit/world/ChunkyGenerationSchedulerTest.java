package ink.ziip.championshipscore.platform.bukkit.world;

import static org.mockito.Mockito.*;

import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;

import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

class ChunkyGenerationSchedulerTest {
    @Test
    void startupTpsOnlyDefersPositiveRadiusWork() {
        var plugin = mock(Plugin.class);
        var server = mock(Server.class);
        var scheduler = mock(GlobalRegionScheduler.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getGlobalRegionScheduler()).thenReturn(scheduler);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        when(server.getTPS()).thenReturn(new double[] {10, 10, 10});
        var world = mock(World.class);
        when(world.getChunkAtAsync(0, 0, true)).thenReturn(new CompletableFuture<>());
        try (var generation = new ChunkyGenerationScheduler(plugin)) {
            generation.submit(world, 0);
            verify(world).getChunkAtAsync(0, 0, true);
            verifyNoInteractions(scheduler);
            generation.cancel(world);
            generation.submit(world, 32);
            verify(scheduler).runDelayed(eq(plugin), any(), eq(100L));
        }
    }
}
