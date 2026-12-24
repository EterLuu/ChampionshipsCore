package ink.ziip.championshipscore.core.game.spatial;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.*;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

class SpawnScatterUtilTest {
    final TeleportPositionsTest.Platform floor = new TeleportPositionsTest.Platform();
    final Location anchor = new Location(floor.world, .5, 64, .5, 90, 5);
    final List<UUID> ids = IntStream.range(0, 64).mapToObj(i -> new UUID(0, i)).toList();

    @Test
    void compactGridFitsSixtyFourAndIsIndependentOfRosterOrder() {
        floor.floor(-2, 2, -2, 2);
        var positions = SpawnScatterUtil.compact(anchor, ids, 7, p -> true);
        assertEquals(positions, SpawnScatterUtil.compact(anchor, ids.reversed(), 7, p -> true));
        assertNotEquals(positions, SpawnScatterUtil.compact(anchor, ids, 8, p -> true));
        assertEquals(64, positions.size());
        for (var a : positions.values()) {
            assertNotSame(a, anchor);
            assertEquals(90, a.getYaw());
            assertTrue(Math.abs(a.getX() - .5) <= 2.2 && Math.abs(a.getZ() - .5) <= 2.2);
            for (var b : positions.values())
                if (a != b)
                    assertTrue(
                            Math.abs(a.getX() - b.getX()) >= .625
                                    || Math.abs(a.getZ() - b.getZ()) >= .625);
        }
        positions.get(ids.getFirst()).setY(999);
        assertEquals(64, anchor.getY());
        assertEquals(63, positions.values().stream().filter(p -> p.getY() == 64).count());
    }

    @Test
    void distinctRingsSkipLiquidsRoofsPortalsHotBlocksAndLowerLayers() {
        floor.floor(-4, 4, -4, 4);
        floor.put(0, 63, 0, Material.AIR);
        floor.put(0, 59, 0, Material.STONE);
        floor.put(1, 64, 0, Material.WATER);
        floor.put(2, 65, 0, Material.STONE);
        floor.put(-1, 63, 0, Material.MAGMA_BLOCK);
        floor.put(-2, 65, 0, Material.NETHER_PORTAL);
        for (int count : List.of(16, 32, 64)) {
            var points =
                    SpawnScatterUtil.allocate(
                            List.of(anchor, anchor.clone()),
                            ids.subList(0, count),
                            42,
                            SpawnScatterUtil.Mode.DISTINCT_FLOOR,
                            p -> Math.abs(p.getBlockX()) <= 4 && Math.abs(p.getBlockZ()) <= 4);
            var cells = new HashSet<List<Integer>>();
            for (var point : points.values()) {
                assertEquals(64, point.getY());
                assertTrue(cells.add(List.of(point.getBlockX(), point.getBlockZ())));
                assertFalse(Math.abs(point.getBlockX()) <= 2 && point.getBlockZ() == 0);
            }
        }
        assertThrows(
                IllegalStateException.class,
                () ->
                        SpawnScatterUtil.allocate(
                                List.of(anchor),
                                ids,
                                0,
                                SpawnScatterUtil.Mode.DISTINCT_FLOOR,
                                p -> p.getX() < 0));
    }
}
