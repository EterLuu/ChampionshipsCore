package ink.ziip.championshipscore.util.world;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

class WorldVirtualizationServiceTest {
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
        String name = clones.draft(template, "Race/X", "Map Y");
        assertEquals("draft_race_x_map_y", name);
        clones.disposeEphemeralWorld(name).join();
        assertFalse(Files.exists(root.resolve(name)));
        assertTrue(Files.isDirectory(template));
    }
}
