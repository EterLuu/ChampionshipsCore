package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.*;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

class TemplateRuntimeServiceTest {
    @TempDir Path root;
    final MapTemplateId race = new MapTemplateId(GameTypeEnum.AceRace, "track");
    final MapTemplateId run = new MapTemplateId(GameTypeEnum.TGTTOS, "round");
    final Map<String, World> loaded = new HashMap<>();
    final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
    WorldManager worlds;
    TemplateRuntimeService runtime;
    Path source;
    Server server;

    @BeforeEach
    void setup() throws Exception {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        server = mock(Server.class);
        var scheduler = mock(BukkitScheduler.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTask(eq(plugin), any(Runnable.class)))
                .thenAnswer(
                        call -> {
                            queue.add(call.getArgument(1));
                            return null;
                        });
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.getDataFolder()).thenReturn(root.toFile());
        when(server.getWorld(anyString()))
                .thenAnswer(call -> loaded.get((String) call.getArgument(0)));
        when(server.unloadWorld(any(World.class), anyBoolean()))
                .thenAnswer(
                        call -> {
                            assertEquals(Boolean.FALSE, call.getArgument(1));
                            World world = call.getArgument(0);
                            return loaded.remove(world.getName(), world);
                        });
        Thread main = Thread.currentThread();
        worlds =
                new WorldManager(plugin) {
                    @Override
                    public java.io.File getDimensionsContainer() {
                        return root.toFile();
                    }

                    @Override
                    public boolean isMainWorld(World world) {
                        return false;
                    }

                    @Override
                    public boolean cloneWithLinks() {
                        return true;
                    }

                    @Override
                    public boolean prepareWorldForFirstLoad(String name) {
                        assertNotSame(main, Thread.currentThread());
                        return true;
                    }

                    @Override
                    public boolean loadWorld(
                            String name, World.Environment environment, boolean readOnly) {
                        assertSame(main, Thread.currentThread());
                        assertTrue(readOnly);
                        World world = mock(World.class);
                        when(world.getName()).thenReturn(name);
                        when(world.getWorldFolder()).thenReturn(root.resolve(name).toFile());
                        return loaded.put(name, world) == null;
                    }
                };
        runtime = worlds.templateRuntime();
        source = Files.createDirectory(root.resolve("source"));
        Files.writeString(source.resolve("level.dat"), "test");
    }

    void publish(MapTemplateId id) throws Exception {
        worlds.templates()
                .publishRevision(
                        id,
                        source,
                        null,
                        null,
                        TemplateConsumptionMode.defaultFor(id.game()),
                        World.Environment.NORMAL,
                        1,
                        -1,
                        null);
    }

    String ready(CompletableFuture<String> future) throws Exception {
        while (!future.isDone()) Objects.requireNonNull(queue.poll(5, TimeUnit.SECONDS)).run();
        return future.join();
    }

    @AfterEach
    void drain() throws Exception {
        worlds.unload();
        while (!queue.isEmpty()) queue.remove().run();
        assertTrue(loaded.isEmpty());
        try (var paths = Files.list(root)) {
            assertFalse(
                    paths.anyMatch(
                            p -> p.getFileName().toString().matches("(inst_|run_|[.]retired-).*")));
        }
    }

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
