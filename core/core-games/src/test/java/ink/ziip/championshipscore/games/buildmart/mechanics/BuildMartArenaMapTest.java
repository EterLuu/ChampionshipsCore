package ink.ziip.championshipscore.games.buildmart.mechanics;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.platform.bukkit.bingo.map.MapColorMatcher;
import ink.ziip.championshipscore.platform.bukkit.map.*;

import org.bukkit.*;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class BuildMartArenaMapTest {
    @Test
    void takesOneSnapshotPerLoadedChunkAndPreservesVoidMargins() {
        var world = mock(World.class);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        var chunk = mock(Chunk.class);
        var snapshot = mock(ChunkSnapshot.class);
        when(world.getChunkAt(0, 0)).thenReturn(chunk);
        when(chunk.getChunkSnapshot(true, false, false)).thenReturn(snapshot);
        when(snapshot.getHighestBlockYAt(anyInt(), anyInt())).thenReturn(65);
        when(snapshot.getBlockType(anyInt(), eq(65), anyInt())).thenReturn(Material.STONE);
        var block = mock(BlockData.class);
        when(snapshot.getBlockData(anyInt(), eq(65), anyInt())).thenReturn(block);
        when(block.getMapColor()).thenReturn(Color.RED);
        var pixels = BuildMartArenaMap.raster(world, 0, 0);
        verify(world, times(1)).getChunkAt(anyInt(), anyInt());
        verify(chunk).getChunkSnapshot(true, false, false);
        byte slate = MapColorMatcher.matchColor(37, 48, 57);
        for (int i = 0; i < pixels.length; i++) {
            int x = i % 128, z = i / 128;
            if (x >= 64 && x < 68 && z >= 64 && z < 68)
                assertEquals(MapColorMatcher.matchColor(242, 0, 0), pixels[i]);
            else assertEquals(slate, pixels[i]);
        }
    }

    @Test
    void imageIsSharedAndOnlyQuantizedCursorMovesSendPackets() {
        var world = mock(World.class);
        var self = mock(Player.class);
        var ally = mock(Player.class);
        when(self.getWorld()).thenReturn(world);
        when(ally.getWorld()).thenReturn(world);
        when(ally.getName()).thenReturn("Ally");
        var updates = new ArrayList<List<DecorationSpec>>();
        var sizes = new ArrayList<Integer>();
        try (var map =
                new BuildMartArenaMap(
                        world,
                        0,
                        0,
                        p -> List.of(ally),
                        (p, id, scale, icons, patch) -> {
                            assertEquals(2, scale);
                            updates.add(icons);
                            sizes.add(patch.pixels().length);
                        })) {
            map.push(self);
            when(self.getX()).thenReturn(.1);
            map.push(self);
            when(ally.getZ()).thenReturn(500d);
            map.push(self);
            when(self.getYaw()).thenReturn(90f);
            map.push(self);
            assertEquals(List.of(16384, 0, 0), sizes);
            assertEquals("frame", updates.getFirst().getFirst().type());
            assertEquals(0x31E061, updates.getFirst().getFirst().name().color().value());
            assertEquals("red_marker", updates.getFirst().getLast().type());
            assertEquals("player_off_map", updates.getLast().getFirst().type());
            assertEquals(4, updates.getLast().getLast().direction());
        }
    }
}
