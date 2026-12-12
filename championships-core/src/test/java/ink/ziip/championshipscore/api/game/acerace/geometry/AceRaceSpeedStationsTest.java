package ink.ziip.championshipscore.api.game.acerace.geometry;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

class AceRaceSpeedStationsTest {
    private record Cell(int x, int y, int z) {}

    private final Set<Cell> reads = new HashSet<>();
    private Cell station;
    private final Block air = block(Material.AIR);
    private final Block red = block(Material.RED_GLAZED_TERRACOTTA);
    private final World world =
            proxy(
                    World.class,
                    (self, method, args) ->
                            switch (method.getName()) {
                                case "equals" -> self == args[0];
                                case "getBlockAt" -> {
                                    Cell cell =
                                            new Cell((int) args[0], (int) args[1], (int) args[2]);
                                    if (!reads.add(cell)) fail("Duplicate read " + cell);
                                    yield cell.equals(station) ? red : air;
                                }
                                default -> throw new AssertionError(method.getName());
                            });

    private static Block block(Material material) {
        return proxy(
                Block.class,
                (self, method, args) -> {
                    if (method.getName().equals("getType")) return material;
                    throw new AssertionError(method.getName());
                });
    }

    @Test
    void stationaryAndShortMovesOnlyReadCentresInsideTheSphere() {
        Location to = new Location(world, -0.5, 70.5, -0.5);
        assertFalse(AceRaceSpeedStations.crossed(to, to, false));
        assertEquals(33, reads.size());
        reads.clear();
        assertFalse(AceRaceSpeedStations.crossed(to.clone().add(0, 0, 1), to, true));
        assertEquals(257, reads.size());
    }

    @Test
    void radiusIsInclusiveAndStationChangesAreVisibleOnTheNextMove() {
        Location to = new Location(world, 0.5, 70.5, 0.5);
        station = new Cell(-2, 70, 0);
        assertTrue(AceRaceSpeedStations.crossed(to, to, false));
        reads.clear();
        station = new Cell(-4, 70, 0);
        assertFalse(AceRaceSpeedStations.crossed(to, to, false));
        reads.clear();
        assertTrue(AceRaceSpeedStations.crossed(to, to, true));
        reads.clear();
        to.add(0.000001, 0, 0);
        assertFalse(AceRaceSpeedStations.crossed(to, to, true));
    }

    @Test
    void fastMovesDetectInteriorStationsButNeverInterpolateBetweenWorlds() {
        Location from = new Location(world, -10.5, 70.5, 0.5);
        Location to = new Location(world, 10.5, 70.5, 0.5);
        station = new Cell(0, 70, 0);
        assertTrue(AceRaceSpeedStations.crossed(from, to, false));
        reads.clear();
        from.setWorld(
                proxy(
                        World.class,
                        (self, method, args) -> {
                            throw new AssertionError(method.getName());
                        }));
        assertFalse(AceRaceSpeedStations.crossed(from, to, false));
        reads.clear();
        station = new Cell(10, 70, 0);
        assertTrue(AceRaceSpeedStations.crossed(from, to, false));
        reads.clear();
        to.setWorld(null);
        assertFalse(AceRaceSpeedStations.crossed(from, to, false));
        assertTrue(reads.isEmpty());
    }

    @Test
    void matchesEveryCandidateOfTheOriginalSamplingRuleIncludingCappedPaths() {
        Random random = new Random(8201);
        for (int i = 0; i < 80; i++) {
            boolean water = i % 2 == 0;
            Location from =
                    new Location(
                            world,
                            random.nextDouble(-50, 50),
                            random.nextDouble(-20, 80),
                            random.nextDouble(-50, 50));
            double span = i < 2 ? 320 : 10;
            Location to =
                    from.clone()
                            .add(
                                    random.nextDouble(-span, span),
                                    random.nextDouble(-span, span),
                                    random.nextDouble(-span, span));
            reads.clear();
            assertFalse(AceRaceSpeedStations.crossed(from, to, water));
            assertEquals(reference(from, to, water ? 4 : 2), reads);
        }
    }

    // Enumerate the old full cubes and take the union of all centres in range.
    private static Set<Cell> reference(Location from, Location to, int radius) {
        Set<Cell> cells = new HashSet<>();
        Vector movement = to.toVector().subtract(from.toVector());
        int samples = Math.min(128, Math.max(1, (int) Math.ceil(movement.length())));
        for (int i = 0; i < samples; i++) {
            Location p =
                    i == 0 ? to : from.clone().add(movement.clone().multiply(i / (double) samples));
            for (int x = p.getBlockX() - radius; x <= p.getBlockX() + radius; x++) {
                for (int y = p.getBlockY() - radius; y <= p.getBlockY() + radius; y++) {
                    for (int z = p.getBlockZ() - radius; z <= p.getBlockZ() + radius; z++) {
                        double dx = p.getX() - (x + 0.5),
                                dy = p.getY() - (y + 0.5),
                                dz = p.getZ() - (z + 0.5);
                        if (dx * dx + dy * dy + dz * dz <= radius * radius)
                            cells.add(new Cell(x, y, z));
                    }
                }
            }
        }
        return cells;
    }
}
