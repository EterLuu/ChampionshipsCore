package ink.ziip.championshipscore.core.game.arena;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

class ArenaChunkPreloaderTest {
    @Test
    void overlappingMatchesKeepTicketUntilLastOwnerReleases() throws Exception {
        withFixture(
                f -> {
                    Set<ArenaChunkPreloader.ChunkTicket> first = new HashSet<>(),
                            second = new HashSet<>();
                    var point = List.of(new Location(f.world, 1, 2, 1));
                    var a = ArenaChunkPreloader.preload(f.plugin, point, 0, first);
                    var b = ArenaChunkPreloader.preload(f.plugin, point, 0, second);
                    f.queued.forEach(Runnable::run);
                    assertTrue(a.isDone());
                    assertTrue(b.isDone());
                    assertEquals(1, f.adds[0]);
                    ArenaChunkPreloader.release(f.plugin, first);
                    assertEquals(0, f.removes[0]);
                    ArenaChunkPreloader.release(f.plugin, second);
                    assertEquals(1, f.removes[0]);
                    ArenaChunkPreloader.release(f.plugin, second);
                    assertEquals(1, f.removes[0]);
                });
    }

    @Test
    void canceledGenerationCannotAcquireTicketFromAlreadyQueuedCallback() throws Exception {
        withFixture(
                f -> {
                    var current = new AtomicBoolean(true);
                    Set<ArenaChunkPreloader.ChunkTicket> tickets = new HashSet<>();
                    var ready =
                            ArenaChunkPreloader.preload(
                                    f.plugin,
                                    List.of(new Location(f.world, 1, 2, 1)),
                                    0,
                                    tickets,
                                    current::get);
                    current.set(false);
                    f.queued.forEach(Runnable::run);
                    assertTrue(ready.isDone());
                    assertTrue(tickets.isEmpty());
                    assertEquals(0, f.adds[0]);
                    assertEquals(0, f.removes[0]);
                });
    }

    @Test
    void ticketFromAnotherPluginSubsystemIsNotReleasedByMatch() throws Exception {
        withFixture(
                f -> {
                    f.ticketAlreadyPresent.set(true);
                    Set<ArenaChunkPreloader.ChunkTicket> tickets = new HashSet<>();
                    ArenaChunkPreloader.preload(
                            f.plugin, List.of(new Location(f.world, 1, 2, 1)), 0, tickets);
                    f.queued.forEach(Runnable::run);
                    ArenaChunkPreloader.release(f.plugin, tickets);
                    assertEquals(1, f.adds[0]);
                    assertEquals(0, f.removes[0]);
                });
    }

    @Test
    void unloadedWorldCannotReceiveQueuedTicketsOrReleaseIntoAnotherGeneration() throws Exception {
        withFixture(
                f -> {
                    var point = List.of(new Location(f.world, 1, 2, 1));
                    Set<ArenaChunkPreloader.ChunkTicket> tickets = new HashSet<>();
                    var ready = ArenaChunkPreloader.preload(f.plugin, point, 0, tickets);
                    f.replaced.set(true);
                    f.queued.forEach(Runnable::run);
                    assertTrue(ready.isCompletedExceptionally());
                    assertTrue(tickets.isEmpty());
                    assertEquals(0, f.adds[0]);
                    f.replaced.set(false);
                    f.queued.clear();
                    ArenaChunkPreloader.preload(f.plugin, point, 0, tickets);
                    f.queued.forEach(Runnable::run);
                    assertEquals(1, f.adds[0]);
                    f.replaced.set(true);
                    ArenaChunkPreloader.release(f.plugin, tickets);
                    assertTrue(tickets.isEmpty());
                    assertEquals(0, f.removes[0]);
                });
    }

    @Test
    void residentRadiusSkipsAsyncLoadsAndScheduler() throws Exception {
        withFixture(
                f -> {
                    f.resident.set(true);
                    var tickets = new HashSet<ArenaChunkPreloader.ChunkTicket>();
                    var ready =
                            ArenaChunkPreloader.preload(
                                    f.plugin, List.of(new Location(f.world, 1, 2, 1)), 1, tickets);
                    assertTrue(ready.isDone());
                    ready.join();
                    assertEquals(9, f.adds[0]);
                    assertTrue(f.loads.isEmpty());
                    assertTrue(f.queued.isEmpty());
                    ArenaChunkPreloader.release(f.plugin, tickets);
                    assertEquals(9, f.removes[0]);
                });
    }

    @Test
    void outOfOrderLoadsScheduleOneCommitAfterLastCompletion() throws Exception {
        withFixture(
                f -> {
                    f.defer.set(true);
                    var tickets = new HashSet<ArenaChunkPreloader.ChunkTicket>();
                    var ready =
                            ArenaChunkPreloader.preload(
                                    f.plugin, List.of(new Location(f.world, 1, 2, 1)), 1, tickets);
                    assertEquals(9, f.loads.size());
                    for (int i = 8; i > 0; i--) f.loads.get(i).complete(f.chunk);
                    assertTrue(f.queued.isEmpty());
                    CompletableFuture.runAsync(() -> f.loads.getFirst().complete(f.chunk)).join();
                    assertEquals(1, f.queued.size());
                    assertFalse(ready.isDone());
                    assertTrue(tickets.isEmpty());
                    f.queued.getFirst().run();
                    ready.join();
                    assertEquals(9, tickets.size());
                    assertEquals(9, f.adds[0]);
                    ArenaChunkPreloader.release(f.plugin, tickets);
                });
    }

    @Test
    void failedLoadRejectsImmediatelyWithoutLateCommit() throws Exception {
        withFixture(
                f -> {
                    f.defer.set(true);
                    var tickets = new HashSet<ArenaChunkPreloader.ChunkTicket>();
                    var ready =
                            ArenaChunkPreloader.preload(
                                    f.plugin, List.of(new Location(f.world, 1, 2, 1)), 1, tickets);
                    f.loads.getFirst().completeExceptionally(new IllegalStateException());
                    assertTrue(ready.isCompletedExceptionally());
                    f.loads.forEach(load -> load.complete(f.chunk));
                    assertTrue(f.queued.isEmpty());
                    assertTrue(tickets.isEmpty());
                });
    }

    private record Fixture(
            TestPlugin plugin,
            World world,
            List<Runnable> queued,
            int[] adds,
            int[] removes,
            AtomicBoolean ticketAlreadyPresent,
            AtomicBoolean replaced,
            AtomicBoolean resident,
            AtomicBoolean defer,
            List<CompletableFuture<Chunk>> loads,
            Chunk chunk) {}

    private interface Action {
        void run(Fixture fixture) throws Exception;
    }

    private static void withFixture(Action action) throws Exception {
        var serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object previous = serverField.get(null);
        try {

            var plugin = allocate(TestPlugin.class);
            var loaded = TestPlugin.class.getDeclaredField("loaded");
            loaded.setAccessible(true);
            loaded.set(plugin, true);
            List<Runnable> queued = new ArrayList<>();
            int[] adds = {0}, removes = {0};
            var present = new AtomicBoolean(false);
            var replaced = new AtomicBoolean();
            var resident = new AtomicBoolean();
            var defer = new AtomicBoolean();
            var loads = new ArrayList<CompletableFuture<Chunk>>();
            Chunk chunk =
                    proxy(
                            Chunk.class,
                            (p, m, a) -> {
                                if (m.getName().equals("addPluginChunkTicket")) {
                                    adds[0]++;
                                    return !present.get();
                                }
                                throw new AssertionError(m.getName());
                            });
            World world =
                    proxy(
                            World.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getName" -> "preload-test";
                                        case "isChunkLoaded" -> resident.get();
                                        case "getChunkAt" -> chunk;
                                        case "getChunkAtAsync" -> {
                                            var load = new CompletableFuture<Chunk>();
                                            loads.add(load);
                                            if (!defer.get()) load.complete(chunk);
                                            yield load;
                                        }
                                        case "removePluginChunkTicket" -> {
                                            removes[0]++;
                                            yield true;
                                        }
                                        default -> throw new AssertionError(m.getName());
                                    });
            BukkitTask task = proxy(BukkitTask.class, (p, m, a) -> null);
            BukkitScheduler scheduler =
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                if (m.getName().equals("runTask")) {
                                    queued.add((Runnable) a[1]);
                                    return task;
                                }
                                throw new AssertionError(m.getName());
                            });
            Server server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "isPrimaryThread" -> true;
                                        case "getWorld" -> replaced.get() ? null : world;
                                        case "getScheduler" -> scheduler;
                                        default -> throw new AssertionError(m.getName());
                                    });
            var pluginServer = org.bukkit.plugin.java.JavaPlugin.class.getDeclaredField("server");
            pluginServer.setAccessible(true);
            pluginServer.set(plugin, server);
            serverField.set(null, server);
            action.run(
                    new Fixture(
                            plugin, world, queued, adds, removes, present, replaced, resident,
                            defer, loads, chunk));
        } finally {
            serverField.set(null, previous);
        }
    }
}
