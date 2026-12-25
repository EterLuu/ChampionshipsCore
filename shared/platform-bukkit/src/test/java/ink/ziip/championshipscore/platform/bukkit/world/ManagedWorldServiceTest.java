package ink.ziip.championshipscore.platform.bukkit.world;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.world.generation.StructureSaltRandomizer;
import ink.ziip.championshipscore.platform.bukkit.world.lifecycle.WorldLifecycleBackend;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Logger;

class ManagedWorldServiceTest {
    @Test
    void freshMountFailureCancelsAndDrainsAlreadyMountedDimensions(@TempDir Path root)
            throws Exception {
        var plugin = mock(Plugin.class, RETURNS_DEEP_STUBS);
        var server = plugin.getServer();
        var lobby = mock(World.class);
        when(server.getWorlds()).thenReturn(List.of(lobby));
        when(server.getWorldContainer()).thenReturn(root.toFile());
        when(lobby.getWorldFolder()).thenReturn(root.resolve("lobby").toFile());
        when(plugin.getDataFolder()).thenReturn(root.resolve("plugins/test").toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        var backend = mock(WorldLifecycleBackend.class);
        var mounted = mock(World.class);
        when(backend.mount(anyString(), any(), anyLong()))
                .thenAnswer(
                        call -> {
                            String name = call.getArgument(0);
                            if (name.endsWith("_nether"))
                                throw new IllegalStateException("nether failed");
                            when(mounted.getName()).thenReturn(name);
                            when(mounted.getWorldFolder())
                                    .thenReturn(Files.createDirectory(root.resolve(name)).toFile());
                            when(server.getWorld(name)).thenReturn(mounted);
                            return mounted;
                        });
        when(backend.drained(mounted)).thenReturn(true);
        try (var schedulers =
                        mockConstruction(
                                PlatformScheduler.class,
                                (scheduler, context) -> {
                                    org.mockito.stubbing.Answer<Object> submit =
                                            call ->
                                                    CompletableFuture.completedFuture(null)
                                                            .thenApply(
                                                                    v ->
                                                                            call.<Supplier<?>>
                                                                                            getArgument(
                                                                                                    0)
                                                                                    .get());
                                    doAnswer(submit).when(scheduler).supplyGlobal(any());
                                    doAnswer(submit).when(scheduler).supplyAsync(any());
                                });
                var salts = mockConstruction(StructureSaltRandomizer.class);
                var generation = mockConstruction(ChunkyGenerationScheduler.class)) {
            var service = new ManagedWorldService(plugin, backend);
            var slot =
                    service.register(
                            GameType.BINGO,
                            WorldBorderSpec.defaults(GameType.BINGO),
                            () -> 42L,
                            w -> {});
            assertTrue(slot.promote().toCompletableFuture().isCompletedExceptionally());
            assertFalse(slot.ready());
            verify(generation.constructed().getFirst()).cancel(mounted);
            verify(backend).closeFailedMount(List.of(mounted));
        }
    }
}
