package ink.ziip.championshipscore.games.tgttos.geometry;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.bukkit.util.VoxelShape;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

class StartCellsTest {
    private final World world = mock(World.class);
    private final Block floor = mock(Block.class), air = mock(Block.class);

    StartCellsTest() {
        when(world.getMaxHeight()).thenReturn(320);
        when(floor.getType()).thenReturn(Material.SMOOTH_STONE_SLAB);
        var shape = mock(VoxelShape.class);
        when(floor.getCollisionShape()).thenReturn(shape);
        when(shape.getBoundingBoxes()).thenReturn(List.of(new BoundingBox(0, .5, 0, 1, 1, 1)));
        when(air.getType()).thenReturn(Material.AIR);
        when(air.isPassable()).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt()))
                .thenAnswer(call -> (int) call.getArgument(1) == 218 ? floor : air);
    }

    @Test
    void fullRectangleDealsDistinctCellsBeforeCycling() {
        var cells = StartCells.scan(world, new Vector(7, 218, 7), new Vector(0, 218, 0));
        assertEquals(64, cells.total());
        var ids = IntStream.range(0, 65).mapToObj(i -> new UUID(0, i)).toList();
        assertThrows(IllegalStateException.class, () -> cells.assign(ids, new Random(42)));
        var assigned = cells.assign(ids, new Random(42), true);
        assertEquals(
                64, new HashSet<>(ids.subList(0, 64).stream().map(assigned::get).toList()).size());
        assertEquals(assigned.get(ids.getFirst()), assigned.get(ids.getLast()));
        assertNotEquals(assigned, cells.assign(ids, new Random(43), true));
        var config = mock(TGTTOSConfig.class);
        when(config.getPlayerSpawnYaw()).thenReturn(-89.7f);
        when(config.getPlayerSpawnPitch()).thenReturn(1.8f);
        assertEquals(
                new Location(world, .5, 219, .5, -89.7f, 1.8f),
                cells.safe().getFirst().location(world, config));
    }

    @Test
    void missingFloorLiquidLowCeilingAndBlockedFeetAreExcluded() {
        var liquid = mock(Block.class);
        when(liquid.isLiquid()).thenReturn(true);
        when(world.getBlockAt(0, 218, 0)).thenReturn(air);
        when(world.getBlockAt(1, 218, 0)).thenReturn(liquid);
        when(world.getBlockAt(2, 220, 0)).thenReturn(floor);
        when(world.getBlockAt(3, 219, 0)).thenReturn(floor);
        var cells = StartCells.scan(world, new Vector(0, 218, 0), new Vector(4, 218, 0));
        assertEquals(5, cells.total());
        assertEquals(new StartCells.Cell(0, 218, 0), cells.firstUnsafe());
        assertEquals(List.of(new StartCells.Cell(4, 218, 0)), cells.safe());
        var roster = List.of(UUID.randomUUID(), UUID.randomUUID());
        assertThrows(IllegalStateException.class, () -> cells.assign(roster, new Random(), false));
        assertEquals(2, cells.assign(roster, new Random(), true).size());
        var empty = StartCells.scan(world, new Vector(0, 218, 0), new Vector(3, 218, 0));
        assertThrows(IllegalStateException.class, () -> empty.assign(roster, new Random(), true));
        assertThrows(
                IllegalStateException.class,
                () -> empty.assign(List.of(UUID.randomUUID()), new Random()));
    }
}
