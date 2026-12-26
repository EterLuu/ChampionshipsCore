package ink.ziip.championshipscore.games.skyisland.runtime;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

class IslandSeatsTest {
    private final World world = mock(World.class);
    private final Location center = new Location(world, 0.5, 76, 0.5);
    private final Map<Vector, Material> blocks = new HashMap<>();

    @BeforeEach
    void setUpWorld() {
        when(world.getBlockAt(any(Location.class)))
                .thenAnswer(
                        call -> {
                            Location at = call.getArgument(0);
                            return block(
                                    at.getBlockX(),
                                    at.getBlockY() - center.getBlockY(),
                                    at.getBlockZ());
                        });
    }

    private Block block(int x, int y, int z) {
        Material type = blocks.getOrDefault(new Vector(x, y, z), Material.AIR);
        return proxy(
                Block.class,
                (self, method, args) ->
                        switch (method.getName()) {
                            case "getType" -> type;
                            case "isSolid" -> type != Material.AIR;
                            case "isPassable" -> type == Material.AIR;
                            case "isLiquid" -> false;
                            case "getRelative" ->
                                    block(x + (int) args[0], y + (int) args[1], z + (int) args[2]);
                            default -> throw new AssertionError(method);
                        });
    }

    @Test
    void uncagedLeafCanopyUsesCardinalSeatsEvenWithCagesEnabled() {
        for (int i = -1; i <= 1; i++) {
            blocks.put(new Vector(i, -1, 0), Material.OAK_LEAVES);
            blocks.put(new Vector(0, -1, i), Material.OAK_LEAVES);
        }

        assertEquals(
                List.of(
                        center.clone().add(-1, 0, 0), center.clone().add(0, 0, -1),
                        center.clone().add(0, 0, 1), center.clone().add(1, 0, 0)),
                IslandSeats.seats(center, true));
    }

    @Test
    void openSpawnNeedsNoWorldEditSession() {
        var session = mock(SkyIslandSession.class, CALLS_REAL_METHODS);
        assertTrue(session.clearGlassCage(center));
    }

    @Test
    void narrowGlassTubeSharesTheSafeCenter() {
        blocks.put(new Vector(0, -1, 0), Material.GLASS);
        blocks.put(new Vector(0, -4, 0), Material.MOSS_BLOCK);
        for (int y = 0; y <= 1; y++) {
            for (int side : List.of(-1, 1)) {
                blocks.put(new Vector(side, y, 0), Material.GLASS);
                blocks.put(new Vector(0, y, side), Material.GLASS);
            }
        }

        var seats = IslandSeats.seats(center, true);
        assertEquals(List.of(center, center, center, center), seats);
        seats.forEach(seat -> assertNotSame(center, seat));
    }

    @Test
    void fullGlassPlatformPrefersDistinctCorners() {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                blocks.put(new Vector(x, -1, z), Material.GLASS);
                blocks.put(new Vector(x, -4, z), Material.MOSS_BLOCK);
            }
        }

        assertEquals(
                List.of(
                        center.clone().add(-1, 0, -1), center.clone().add(1, 0, -1),
                        center.clone().add(-1, 0, 1), center.clone().add(1, 0, 1)),
                IslandSeats.seats(center, true));
    }

    @Test
    void rejectsVoidWithoutFloor() {
        assertUnsafeLanding();
    }

    @Test
    void rejectsGlassFloorOverVoid() {
        blocks.put(new Vector(0, -1, 0), Material.GLASS);
        assertUnsafeLanding();
    }

    @Test
    void nearbyGlassStillRequiresAGlassFloor() {
        blocks.put(new Vector(0, -1, 0), Material.MOSS_BLOCK);
        blocks.put(new Vector(1, 0, 0), Material.GLASS);
        assertUnsafeLanding();
    }

    private void assertUnsafeLanding() {
        var failure =
                assertThrows(IllegalArgumentException.class, () -> IslandSeats.seats(center, true));
        assertEquals("team-spawn-points: unsafe landing", failure.getMessage());
    }
}
