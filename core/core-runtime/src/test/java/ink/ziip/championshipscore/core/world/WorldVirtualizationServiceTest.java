package ink.ziip.championshipscore.core.world;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.world.template.AnvilGridComposer;
import ink.ziip.championshipscore.core.world.template.AnvilGridComposer.CellSpec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

class WorldVirtualizationServiceTest {
    @Test
    void sharedCopiesStageOnceAndRetireOnlyAfterLastLeaseAndIdleWindow() throws Exception {
        var server = Thread.currentThread();
        var loaded = new HashSet<String>();
        var time = new AtomicLong();
        var main = new LinkedBlockingQueue<Runnable>();
        var stages = new AtomicInteger();
        try (var io = Executors.newSingleThreadExecutor()) {
            var service =
                    new WorldVirtualizationService(
                            loaded::contains, n -> false, loaded::remove, time::get, io, main::add);
            service.register(
                    "acerace",
                    () ->
                            () -> {
                                assertNotSame(server, Thread.currentThread());
                                stages.incrementAndGet();
                                return true;
                            },
                    () -> {
                        assertSame(server, Thread.currentThread());
                        assertEquals(1, stages.get());
                        return loaded.add("acerace");
                    });
            assertFalse(service.ensureWorldLoaded("acerace"));
            var first = service.acquire(Set.of("acerace"));
            var second = service.acquire(Set.of("acerace"));
            assertFalse(first.ready().isDone());
            assertTrue(loaded.isEmpty());
            main.poll(5, TimeUnit.SECONDS).run();
            first.ready().join();
            second.ready().join();
            first.close();
            first.close();
            time.set(400);
            service.unloadIdle(300);
            assertTrue(service.leased("acerace"));
            assertTrue(loaded.contains("acerace"));
            second.close();
            time.set(699);
            service.unloadIdle(300);
            assertTrue(loaded.contains("acerace"));
            time.set(700);
            service.unloadIdle(300);
            assertTrue(loaded.isEmpty());
            try (var third = service.acquire(Set.of("acerace"))) {
                third.ready().join();
            }
            assertEquals(1, stages.get());
        }
    }

    @Test
    void replacementExcludesTeleportAndOtherMountsUntilComplete() {
        var loaded = new HashSet<String>();
        var service =
                new WorldVirtualizationService(
                        loaded::contains, n -> false, loaded::remove, () -> 0L);
        service.register("arena", () -> loaded.add("arena"));
        var operation = new CompletableFuture<Boolean>();
        assertTrue(service.reserveReplacement("arena", operation));
        assertFalse(service.reserveReplacement("arena", new CompletableFuture<>()));
        assertFalse(service.ensureWorldLoaded("arena"));
        assertTrue(service.acquire(List.of("arena")).ready().isCompletedExceptionally());
        assertFalse(service.leased("arena"));
        assertTrue(loaded.isEmpty());
        operation.complete(true);
        assertTrue(service.ensureWorldLoaded("arena"));
    }

    @Test
    void staleStageAndPartialAcquisitionCannotAffectNewOwners() {
        var queue = new ArrayDeque<Runnable>();
        var loaded = new HashSet<>(Set.of("lesson"));
        var service =
                new WorldVirtualizationService(
                        loaded::contains,
                        n -> false,
                        loaded::remove,
                        () -> 0L,
                        queue::add,
                        queue::add);
        service.register("arena", () -> () -> true, () -> loaded.add("arena"));
        var attempt = service.acquire(Set.of("lesson", "arena"));
        var other = service.acquire(Set.of("lesson"));
        queue.removeFirst().run();
        service.forget("arena");
        queue.removeFirst().run();
        assertTrue(attempt.ready().isCompletedExceptionally());
        assertFalse(loaded.contains("arena"));
        assertTrue(service.leased("lesson"));
        other.close();
        assertFalse(service.leased("lesson"));
    }

    @Test
    void lazyMountCountsRepeatedKeysAndResetsIdleForOccupiedWorlds() {
        var loaded = new HashSet<String>();
        var busy = new HashSet<String>();
        var time = new AtomicLong();
        var service =
                new WorldVirtualizationService(
                        loaded::contains, busy::contains, loaded::remove, time::get);
        service.register("arena", () -> loaded.add("arena"));
        service.register("broken", () -> false);
        loaded.add("lobby");
        assertFalse(service.acquireArenaWorld("broken", "a"));
        assertFalse(service.leased("broken"));
        assertFalse(loaded.contains("arena"));
        for (String key : List.of("editor", "match", "match"))
            assertTrue(service.acquireArenaWorld("arena", key));
        service.releaseArenaWorld("arena", "editor");
        service.releaseArenaWorld("arena", "match");
        service.releaseArenaWorld("arena", "unknown");
        time.set(1000);
        service.unloadIdle(300);
        assertTrue(loaded.contains("arena"));
        service.releaseArenaWorld("arena", "match");
        time.set(1299);
        service.unloadIdle(300);
        assertTrue(loaded.contains("arena"));
        busy.add("arena");
        time.set(1400);
        service.unloadIdle(300);
        busy.clear();
        time.set(1500);
        service.unloadIdle(300);
        assertTrue(loaded.contains("arena"));
        time.set(1800);
        service.unloadIdle(300);
        assertEquals(Set.of("lobby"), loaded);
        assertTrue(service.ensureWorldLoaded("arena"));
    }

    @Test
    void readOnlyRevisionsYieldWritableIndependentMounts(@TempDir Path root) throws IOException {
        org.junit.jupiter.api.Assumptions.assumeTrue(
                Files.getFileStore(root).supportsFileAttributeView("posix"));
        var source = Files.createDirectory(root.resolve("source"));
        var paths = List.of("region/r.0.0.mca", "poi/r.0.0.mca", "entities/r.0.0.mca", "level.dat");
        var readOnly = Set.of(PosixFilePermission.OWNER_READ);
        for (var name : paths) {
            var file = source.resolve(name);
            Files.createDirectories(file.getParent());
            Files.setPosixFilePermissions(Files.writeString(file, "published"), readOnly);
        }
        for (boolean links : List.of(false, true)) {
            var target = root.resolve("mount-" + links);
            AnvilGridComposer.compose(List.of(new CellSpec(0, source, 0, 0, 0, 0)), target, links);
            for (var name : paths) {
                var copy = target.resolve(name);
                assertFalse(Files.isSameFile(source.resolve(name), copy));
                assertTrue(
                        Files.getPosixFilePermissions(copy)
                                .contains(PosixFilePermission.OWNER_WRITE));
                Files.writeString(copy, "runtime");
                assertEquals("published", Files.readString(source.resolve(name)));
                assertEquals(readOnly, Files.getPosixFilePermissions(source.resolve(name)));
            }
        }
    }

    @Test
    void immutableLinksDetachBeforeAnyWriteAndNeverFollowSymlinks(@TempDir Path root)
            throws Exception {
        Path template = Files.createDirectory(root.resolve("template"));
        for (String name : List.of("level.dat", "paper-world.yml", "uid.dat", "session.lock"))
            Files.writeString(template.resolve(name), "source");
        Files.createSymbolicLink(template.resolve("bad"), root);
        Files.createSymbolicLink(template.resolve("bad.mca"), template.resolve("level.dat"));
        for (String folder : List.of("region", "poi", "entities"))
            Files.writeString(
                    Files.createDirectory(template.resolve(folder)).resolve("r.0.0.mca"),
                    "immutable");
        Path target = root.resolve("run_game_123");
        EphemeralWorldClone.copyTemplate(template, target, true);
        for (String name : List.of("bad", "bad.mca", "session.lock", "uid.dat"))
            assertFalse(Files.exists(target.resolve(name), LinkOption.NOFOLLOW_LINKS));
        for (String name : List.of("level.dat", "paper-world.yml"))
            assertFalse(Files.isSameFile(template.resolve(name), target.resolve(name)));
        for (String folder : List.of("region", "poi", "entities")) {
            String path = folder + "/r.0.0.mca";
            assertTrue(Files.isSameFile(template.resolve(path), target.resolve(path)));
        }
        EphemeralWorldClone.detachRegions(target);
        Files.writeString(target.resolve("region/r.0.0.mca"), "changed");
        assertEquals("immutable", Files.readString(template.resolve("region/r.0.0.mca")));
        assertThrows(
                IOException.class,
                () ->
                        EphemeralWorldClone.copyTemplate(
                                template.resolve("bad"), root.resolve("draft"), true));
        var worlds = mock(WorldManager.class);
        when(worlds.getWorldFolder(anyString()))
                .thenAnswer(call -> root.resolve((String) call.getArgument(0)).toFile());
        var clones = new EphemeralWorldClone(worlds);
        for (String name : List.of("template", "run_fake", "draft_../template", "run_game_123"))
            assertThrows(IllegalArgumentException.class, () -> clones.disposeEphemeralWorld(name));
        when(worlds.prepareWorldForFirstLoad(anyString())).thenReturn(true);
        String name =
                clones.stageEdit(
                                template,
                                new ink.ziip.championshipscore.spi.world.MapTemplateId(
                                        ink.ziip.championshipscore.spi.game.GameTypeEnum.AceRace,
                                        "Map Y"))
                        .join();
        assertEquals("edit_acerace_map_y", name);
        clones.disposeEphemeralWorld(name).join();
        assertFalse(Files.exists(root.resolve(name)));
        assertTrue(Files.isDirectory(template));
    }
}
