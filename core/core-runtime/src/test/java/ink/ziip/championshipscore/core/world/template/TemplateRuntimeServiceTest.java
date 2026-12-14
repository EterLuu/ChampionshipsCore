package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.*;
import org.junit.jupiter.api.*;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

class TemplateRuntimeServiceTest extends TemplateWorldFixture {
    @Test
    void sharedMountSurvivesConsecutiveUsesAndIdleHonorsPlayers() throws Exception {
        publish(race);
        var a = runtime.acquireNonConsumable(race);
        var b = runtime.acquireNonConsumable(race);
        String name = ready(a.readyWorldName());
        assertEquals("inst_acerace_track_r1", name);
        assertEquals(name, ready(b.readyWorldName()));
        a.close();
        a.close();
        worlds.virtualization().unloadIdle(0);
        World world = loaded.get(name);
        b.close();
        var c = runtime.acquireNonConsumable(race);
        assertEquals(name, ready(c.readyWorldName()));
        assertSame(world, loaded.get(name));
        c.close();
        var player = mock(org.bukkit.entity.Player.class);
        when(world.getPlayers()).thenReturn(List.of(player));
        worlds.virtualization().unloadIdle(0);
        assertTrue(loaded.containsKey(name));
        when(world.getPlayers()).thenReturn(List.of());
        worlds.virtualization().unloadIdle(0);
        assertFalse(Files.exists(root.resolve(name)));
        assertFalse(worlds.virtualization().names().contains(name));
        verify(server).unloadWorld(world, false);
        assertEquals(name, ready(runtime.acquireNonConsumable(race).readyWorldName()));
    }

    @Test
    void hotSwapWaitsForLastLeaseAndRetiresIdleImmediately() throws Exception {
        publish(race);
        var a = runtime.acquireNonConsumable(race);
        var b = runtime.acquireNonConsumable(race);
        String first = ready(a.readyWorldName());
        publish(race);
        AtomicInteger callbacks = new AtomicInteger();
        runtime.applyPublishedRevision(race, 2, callbacks::incrementAndGet);
        assertEquals(2, runtime.pendingRevision(race).orElseThrow());
        assertEquals(Set.of(1), runtime.activeRevisions(race));
        var external = worlds.virtualization().acquire(List.of(first));
        a.close();
        assertEquals(0, callbacks.get());
        assertTrue(loaded.containsKey(first));
        b.close();
        assertEquals(0, callbacks.get());
        external.close();
        assertTrue(runtime.pendingRevision(race).isEmpty());
        assertEquals(1, callbacks.get());
        assertFalse(Files.exists(root.resolve(first)));
        var next = runtime.acquireNonConsumable(race);
        assertEquals(2, next.revision());
        String second = ready(next.readyWorldName());
        next.close();
        publish(race);
        runtime.applyPublishedRevision(race, 3, callbacks::incrementAndGet);
        assertEquals(2, callbacks.get());
        assertFalse(loaded.containsKey(second));
        assertEquals(
                race.instanceWorldName(3),
                ready(runtime.acquireNonConsumable(race).readyWorldName()));
    }

    @Test
    void freshRunsAndStandbyInvalidation() throws Exception {
        publish(run);
        String stale = runtime.prestageConsumable(run).get(5, TimeUnit.SECONDS);
        assertTrue(loaded.isEmpty());
        publish(run);
        runtime.applyPublishedRevision(run, 2, () -> {});
        assertFalse(Files.exists(root.resolve(stale)));
        String staged = runtime.prestageConsumable(run).get(5, TimeUnit.SECONDS);
        var single = runtime.acquireConsumable(run);
        assertEquals(staged, ready(single.readyWorldName()));
        assertEquals(List.of(new GridCellBinding(run, 0, 0, 2)), single.cells());
        single.close();
        single.close();
        assertFalse(Files.exists(root.resolve(staged)));
        var grid = runtime.acquireCompositeGrid(run.game(), List.of(run, run));
        String name = ready(grid.readyWorldName());
        assertNotEquals(staged, name);
        assertTrue(name.startsWith("run_tgttos_"));
        assertEquals(
                List.of(
                        new GridCellBinding(run, -512, 512, 2),
                        new GridCellBinding(run, 3584, 512, 2)),
                grid.cells());
        grid.close();
        assertFalse(Files.exists(root.resolve(name)));
        runtime.prestageConsumable(run);
        runtime.acquireConsumable(run).close();
        runtime.acquireConsumable(run);
    }

    @Test
    void migrationUsesLegacySnapshotWithoutPublishing() throws Exception {
        Path legacy = Files.createDirectories(root.resolve("maps/acerace_track"));
        Files.writeString(legacy.resolve("level.dat"), "legacy");
        var lease = runtime.acquireNonConsumable(race);
        assertEquals(0, lease.revision());
        assertEquals(
                "legacy",
                Files.readString(root.resolve(ready(lease.readyWorldName())).resolve("level.dat")));
        assertFalse(worlds.templates().hasPublishedRevision(race));
    }

    @Test
    void failedStagePreservesForeignFolderAndCanRetry() throws Exception {
        publish(race);
        var folder = Files.createDirectory(root.resolve(race.instanceWorldName(1)));
        var foreign = Files.writeString(folder.resolve("foreign"), "unowned");
        var failed = runtime.acquireNonConsumable(race);
        assertThrows(CompletionException.class, () -> ready(failed.readyWorldName()));
        assertTrue(worlds.virtualization().names().isEmpty());
        assertTrue(runtime.activeRevisions(race).isEmpty());
        assertEquals("unowned", Files.readString(foreign));
        Files.delete(foreign);
        Files.delete(folder);
        assertEquals(
                race.instanceWorldName(1),
                ready(runtime.acquireNonConsumable(race).readyWorldName()));
    }

    @Test
    void closingBeforeMountCannotResurrectSession() throws Exception {
        publish(run);
        var lease = runtime.acquireConsumable(run);
        lease.close();
        assertTrue(lease.readyWorldName().isCompletedExceptionally());
        while (!runtime.activeRevisions(run).isEmpty())
            Objects.requireNonNull(queue.poll(5, TimeUnit.SECONDS)).run();
        assertTrue(loaded.isEmpty());
        assertTrue(worlds.virtualization().names().isEmpty());
    }
}
