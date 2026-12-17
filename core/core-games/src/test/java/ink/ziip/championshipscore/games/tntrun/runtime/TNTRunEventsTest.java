package ink.ziip.championshipscore.games.tntrun.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;

class TNTRunEventsTest {
    final TNTRunSession session = mock(TNTRunSession.class);
    final TNTRunEvents events = new TNTRunEvents(session);
    final World world = mock(World.class);
    final Location origin = new Location(world, 5, 70, 8);
    final Block first = mock(Block.class), second = mock(Block.class), last = mock(Block.class);
    final List<Block> blocks = new ArrayList<>(List.of(first, second, last));

    private void explode(boolean entity, boolean protectedFloor) {
        when(session.inside(origin)).thenReturn(true);
        when(first.getType()).thenReturn(Material.SAND);
        when(second.getType()).thenReturn(Material.TNT);
        when(first.getWorld()).thenReturn(world);
        when(second.getX()).thenReturn(-1);
        when(second.getY()).thenReturn(70);
        when(second.getZ()).thenReturn(2);
        if (protectedFloor)
            when(session.getBlockUnderLocation(new Location(world, -1, 69, 2), 0.3))
                    .thenReturn(second);
        if (entity) {
            var event = mock(EntityExplodeEvent.class);
            when(event.getLocation()).thenReturn(origin);
            when(event.blockList()).thenReturn(blocks);
            events.onEntityExplode(event);
            verify(event).setYield(0);
            verify(event, times(protectedFloor ? 1 : 0)).setCancelled(true);
        } else {
            var event = mock(BlockExplodeEvent.class);
            var source = mock(Block.class);
            when(event.getBlock()).thenReturn(source);
            when(source.getLocation()).thenReturn(origin);
            when(event.blockList()).thenReturn(blocks);
            events.onBlockExplode(event);
            verify(event).setYield(0);
            verify(event, times(protectedFloor ? 1 : 0)).setCancelled(true);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void alreadyCancelledBlastsCannotClearTerrain(boolean entity) {
        if (entity) {
            var event = mock(EntityExplodeEvent.class);
            when(event.isCancelled()).thenReturn(true);
            events.onEntityExplode(event);
            verify(event, never()).blockList();
        } else {
            var event = mock(BlockExplodeEvent.class);
            when(event.isCancelled()).thenReturn(true);
            events.onBlockExplode(event);
            verify(event, never()).blockList();
        }
        verifyNoInteractions(session);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void protectedFloorStopsInspectionBeforeAnyWrites(boolean entity) {
        explode(entity, true);
        assertEquals(3, blocks.size());
        verifyNoInteractions(last);
        verify(first, never()).setType(any(), anyBoolean());
        verify(second, never()).setType(any(), anyBoolean());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void permittedBlastRemovesOnlySolidBlocksWithoutPhysics(boolean entity) {
        when(last.getType()).thenReturn(Material.AIR);
        explode(entity, false);
        assertTrue(blocks.isEmpty());
        verify(first).setType(Material.AIR, false);
        verify(second).setType(Material.AIR, false);
        verify(last, never()).setType(any(), anyBoolean());
        verify(first, never()).getLocation();
    }
}
