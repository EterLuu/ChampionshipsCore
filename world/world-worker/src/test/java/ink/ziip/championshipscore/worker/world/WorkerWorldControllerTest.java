package ink.ziip.championshipscore.worker.world;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoWorldRules;
import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldSlot;
import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.support.TestObjects;

import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;

class WorkerWorldControllerTest {
    @Test
    void promotionFailuresKeepUsedWorldsUnavailableUntilSuccessfulRetry() throws Exception {
        var plugin = mock(Plugin.class);
        when(plugin.getLogger()).thenReturn(mock(Logger.class));
        var config = mock(WorkerConfig.class);
        when(config.slotId()).thenReturn("minehunt");
        var controller = new WorkerWorldController(plugin, config);
        var slot = mock(ManagedWorldSlot.class);
        when(slot.active()).thenReturn(mock(WorldTriad.class));
        TestObjects.set(controller, "slot", slot);
        var portals = mock(Runnable.class);
        doThrow(new IllegalStateException("Portal cleanup failed")).when(portals).run();
        TestObjects.set(controller, "closePortals", portals);
        var failed = new CompletableFuture<Void>();
        var retry = new CompletableFuture<Void>();
        when(slot.promote())
                .thenReturn(failed)
                .thenThrow(new IllegalStateException("Promotion failed"))
                .thenReturn(retry);

        var first = controller.promote().toCompletableFuture();
        assertFalse(controller.available());
        failed.completeExceptionally(new IllegalStateException("Generation failed"));
        assertThrows(CompletionException.class, first::join);
        assertFalse(controller.available());
        assertThrows(
                CompletionException.class, () -> controller.promote().toCompletableFuture().join());
        assertFalse(controller.available());
        var last = controller.promote().toCompletableFuture();
        assertFalse(controller.available());
        retry.complete(null);
        last.join();
        assertTrue(controller.available());
        verify(portals).run();
    }

    @Test
    void endMatchFreezesLoadedDimensionsEvenWhenNetherIsMissing() {
        var plugin = mock(Plugin.class);
        var server = mock(Server.class);
        var logger = mock(Logger.class);
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.getServer()).thenReturn(server);
        var config = mock(WorkerConfig.class);
        when(config.slotId()).thenReturn("bingo");
        var controller = new WorkerWorldController(plugin, config);
        var overworld = mock(World.class);
        var end = mock(World.class);
        when(server.getWorld("bingo")).thenReturn(overworld);
        when(server.getWorld("bingo_the_end")).thenReturn(end);
        when(overworld.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(end.getEnvironment()).thenReturn(World.Environment.THE_END);

        try (var rules = mockStatic(BingoWorldRules.class)) {
            controller.endMatch();
            rules.verify(
                    () ->
                            BingoWorldRules.applyPhase(
                                    overworld, BingoWorldRules.Phase.WAITING, true));
            rules.verify(
                    () -> BingoWorldRules.applyPhase(end, BingoWorldRules.Phase.WAITING, false));
            rules.verify(() -> BingoWorldRules.setPvp(List.of(overworld, end), true));
        }
        verify(logger).warning(anyString());
    }

    @Test
    void prepareInvalidatesBeforeChangingBordersEvenIfSetupAborts() throws Exception {
        var config = mock(WorkerConfig.class);
        when(config.slotId()).thenReturn("minehunt");
        var controller = new WorkerWorldController(mock(Plugin.class), config);
        var slot = mock(ManagedWorldSlot.class);
        var active = mock(WorldTriad.class);
        when(slot.active()).thenReturn(active);
        TestObjects.set(controller, "slot", slot);
        var manifest = mock(MatchManifest.class);
        when(manifest.slotId()).thenReturn("bingo");
        assertNull(controller.prepare(manifest));
        verify(slot, never()).markUsed(any());
        when(manifest.slotId()).thenReturn("minehunt");
        var spec = WorldBorderSpec.defaults(GameType.MINEHUNT);
        when(manifest.worldBorder()).thenReturn(spec);
        doThrow(new IllegalStateException()).when(slot).configure(spec);
        assertThrows(IllegalStateException.class, () -> controller.prepare(manifest));
        var order = inOrder(slot);
        order.verify(slot).markUsed(active);
        order.verify(slot).configure(spec);
    }
}
