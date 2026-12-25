package ink.ziip.championshipscore.games.prepare;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.Set;

class BasinMechanismsTest {
    @Test
    void persistentMapTagsAndTypesAreBothRequired() {
        for (String tag :
                Set.of(
                        "elevator",
                        "elevator.base",
                        "elevator.barrier",
                        "trap.quicksand.block",
                        "trap.quicksand.rope.1",
                        "meteor_spawner",
                        "item_spawner",
                        "furniture.lost_artifact")) {
            assertTrue(BasinMechanisms.allowed(EntityType.MARKER, true, Set.of(tag)));
            assertTrue(BasinMechanisms.allowed(EntityType.BLOCK_DISPLAY, true, Set.of(tag)));
            assertFalse(BasinMechanisms.allowed(EntityType.INTERACTION, false, Set.of(tag)));
            assertFalse(BasinMechanisms.allowed(EntityType.PLAYER, true, Set.of(tag)));
            assertFalse(BasinMechanisms.allowed(EntityType.ITEM, true, Set.of(tag)));
        }
        assertFalse(BasinMechanisms.allowed(EntityType.TEXT_DISPLAY, true, Set.of("preview")));
        assertFalse(BasinMechanisms.allowed(EntityType.ITEM_DISPLAY, true, Set.of("elevatorFake")));
    }

    @Test
    void translationPreservesFractionalPositionOrientationAndInput() {
        var at = new Location(null, -1.5, 22, 33.5, 19, 34);
        assertEquals(
                new Location(null, 126.5, 22, 33.5, 19, 34),
                BasinMechanisms.translate(at, new Vector(-16, 0, 32), new Vector(112, 0, 32)));
        assertEquals(-1.5, at.getX());
    }

    @Test
    void repeatedSyncLoadsChunksRebuildsRidersAndNeverRemovesUnrelatedEntities() {
        var config = mock(HotyCodyDuskyConfig.class);
        when(config.getCopyBoxes())
                .thenReturn(
                        List.of(
                                new BoundingBox(0, 0, 0, 16, 16, 16),
                                new BoundingBox(32, 0, 0, 48, 16, 16)));
        var world = mock(World.class);
        var a = mock(Chunk.class);
        var b = mock(Chunk.class);
        when(world.getChunkAt(0, 0)).thenReturn(a);
        when(world.getChunkAt(2, 0)).thenReturn(b);
        var source = rig(world, 1);
        var rider = rig(world, 2);
        when(source.getPassengers()).thenReturn(List.of(rider));
        when(a.getEntities()).thenReturn(new Entity[] {source, rider});
        var items = mock(Entity.class);
        when(items.getLocation()).thenReturn(new Location(world, 38, 1, 1));
        when(items.getType()).thenReturn(EntityType.ITEM);
        var old = rig(world, 33);
        var outside = rig(world, 48);
        var first = rig(world, 33);
        var child = rig(world, 34);
        var second = rig(world, 33);
        var next = rig(world, 34);
        when(b.getEntities())
                .thenReturn(
                        new Entity[] {old, items, outside},
                        new Entity[] {first, child, items, outside});
        when(source.copy()).thenReturn(first, second);
        when(rider.copy()).thenReturn(child, next);
        BasinMechanisms.replicate(world, config);
        BasinMechanisms.replicate(world, config);
        verify(old).remove();
        verify(first).remove();
        verify(child).remove();
        verify(second).spawnAt(new Location(world, 33, 1, 1));
        verify(first).addPassenger(child);
        verify(second).addPassenger(next);
        for (Entity e : List.of(items, outside, source, rider, second, next))
            verify(e, never()).remove();
    }

    private static Entity rig(World world, int x) {
        var entity = mock(Entity.class);
        when(entity.getType()).thenReturn(EntityType.BLOCK_DISPLAY);
        when(entity.isPersistent()).thenReturn(true);
        when(entity.getUniqueId()).thenReturn(UUID.randomUUID());
        when(entity.getScoreboardTags()).thenReturn(Set.of("trap.quicksand.rope"));
        when(entity.getLocation()).thenReturn(new Location(world, x, 1, 1));
        when(entity.spawnAt(any())).thenReturn(true);
        when(entity.addPassenger(any())).thenReturn(true);
        return entity;
    }

    @Test
    void verificationRequiresFreshUuidsRelativePositionsAndPassengerTree() {
        var config = mock(HotyCodyDuskyConfig.class);
        when(config.getCopyBoxes())
                .thenReturn(
                        List.of(
                                new BoundingBox(0, 0, 0, 16, 16, 16),
                                new BoundingBox(32, 0, 0, 48, 16, 16)));
        var world = mock(World.class);
        var a = mock(Chunk.class);
        var b = mock(Chunk.class);
        when(world.getChunkAt(0, 0)).thenReturn(a);
        when(world.getChunkAt(2, 0)).thenReturn(b);
        var parent = rig(world, 1);
        var rider = rig(world, 2);
        var copy = rig(world, 33);
        var child = rig(world, 34);
        when(parent.getPassengers()).thenReturn(List.of(rider));
        when(a.getEntities()).thenReturn(new Entity[] {parent, rider});
        when(b.getEntities()).thenReturn(new Entity[] {copy, child});
        assertThrows(IllegalArgumentException.class, () -> BasinMechanisms.verify(world, config));
        when(copy.getPassengers()).thenReturn(List.of(child));
        assertEquals(2, BasinMechanisms.verify(world, config));
        when(child.getLocation()).thenReturn(new Location(world, 35, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> BasinMechanisms.verify(world, config));
        when(child.getLocation()).thenReturn(new Location(world, 34, 1, 1));
        var reused = rider.getUniqueId();
        when(child.getUniqueId()).thenReturn(reused);
        assertThrows(IllegalArgumentException.class, () -> BasinMechanisms.verify(world, config));
    }
}
