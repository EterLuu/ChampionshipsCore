package ink.ziip.championshipscore.platform.bukkit.world.lifecycle;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.*;

class WorldLifecycleBackendTest {
    @Test
    void craftWorldEnumerationUsesStableInsertionOrderedSnapshots() {
        var worlds = new FoliaWorldLifecycleBridge.SnapshotMap<>(Map.of("world", 0));
        worlds.put("g1", 1);
        worlds.put("g2", 2);
        var old = worlds.values().iterator();
        assertEquals(0, old.next());
        assertTrue(worlds.remove("g1", 1));
        worlds.put("g3", 3);
        assertEquals(1, old.next());
        assertEquals(2, old.next());
        assertFalse(old.hasNext());
        assertEquals(List.of("world", "g2", "g3"), List.copyOf(worlds.keySet()));
        assertThrows(UnsupportedOperationException.class, () -> worlds.values().clear());
    }

    @Test
    void refuseIncompleteOrDuplicateTriads() {
        var worlds = triad();
        WorldLifecycleBackend.requireTriad(worlds);
        assertThrows(
                IllegalArgumentException.class,
                () -> WorldLifecycleBackend.requireTriad(worlds.subList(0, 2)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        WorldLifecycleBackend.requireTriad(
                                List.of(worlds.getFirst(), worlds.get(1), worlds.get(1))));
        when(worlds.getLast().getEnvironment()).thenReturn(World.Environment.NETHER);
        assertThrows(
                IllegalArgumentException.class, () -> WorldLifecycleBackend.requireTriad(worlds));
    }

    @Test
    void rejectForeignGenerationOrSeedBeforeUnload() {
        var worlds = triad();
        var end = worlds.getLast();
        when(end.getName()).thenReturn("test_g2_the_end");
        assertThrows(
                IllegalArgumentException.class, () -> WorldLifecycleBackend.requireTriad(worlds));
        when(end.getName()).thenReturn("test_g1_the_end");
        when(end.getSeed()).thenReturn(42L);
        assertThrows(
                IllegalArgumentException.class, () -> WorldLifecycleBackend.requireTriad(worlds));
    }

    @Test
    void paperChecksAllThreeDimensionsBeforeFirstUnloadAndHonorsVeto() {
        var plugin = mock(Plugin.class);
        var server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.isPrimaryThread()).thenReturn(true);
        var worlds = triad();
        var all = new ArrayList<>(worlds);
        all.addFirst(mock(World.class));
        when(server.getWorlds()).thenReturn(all);
        for (var world : worlds) when(server.getWorld(world.getUID())).thenReturn(world);
        var backend = new PaperWorldLifecycleBackend(plugin);
        var end = worlds.getLast();
        when(end.getPlayers()).thenReturn(List.of(mock(org.bukkit.entity.Player.class)));
        assertFalse(backend.close(worlds));
        verify(server, never()).unloadWorld(any(World.class), anyBoolean());
        when(end.getPlayers()).thenReturn(List.of());
        when(server.unloadWorld(worlds.getFirst(), false)).thenReturn(true);
        assertFalse(backend.close(worlds));
        verify(server).unloadWorld(worlds.get(1), false);
        verify(server, never()).unloadWorld(end, false);
    }

    private static List<World> triad() {
        List<World> worlds = new ArrayList<>();
        for (var env :
                List.of(
                        World.Environment.NORMAL,
                        World.Environment.NETHER,
                        World.Environment.THE_END)) {
            var world = mock(World.class);
            when(world.getUID()).thenReturn(UUID.randomUUID());
            when(world.getEnvironment()).thenReturn(env);
            when(world.getName())
                    .thenReturn(
                            List.of("test_g1", "test_g1_nether", "test_g1_the_end")
                                    .get(worlds.size()));
            worlds.add(world);
        }
        return worlds;
    }
}
