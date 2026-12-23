package ink.ziip.championshipscore.games.craftingfeast.geometry;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

class FeastFloorTest {
    // Synthetic two-room grid. Tables block a cross of five cells each.
    private static final int WIDTH = 33, HEIGHT = 25, DIVIDER = 12, AISLE = WIDTH / 2;
    private static final Location ENTRANCE = point(AISLE + .5, .5);
    private static final Location COUNTER = point(AISLE + .5, HEIGHT - .5);
    private static final int[] TABLES_X = {4, 10, 22, 28};
    private static final int[] TABLES_Z = {5, 18};

    private static Location point(double x, double z) {
        return new Location(null, x, 64, z);
    }

    private static boolean open(int x, int z) {
        if (x < 0 || z < 0 || x >= WIDTH || z >= HEIGHT) return false;
        if (Math.abs(z - DIVIDER) <= 1) return x >= AISLE - 1 && x <= AISLE + 2;
        for (int tx : TABLES_X)
            for (int tz : TABLES_Z) if (Math.abs(x - tx) + Math.abs(z - tz) <= 1) return false;
        return true;
    }

    private static List<Location> line() {
        List<Location> line = new ArrayList<>();
        for (int z = HEIGHT - 1; z >= DIVIDER - 3; z--) line.add(point(AISLE + .5, z + .5));
        for (int z = DIVIDER - 3; z < HEIGHT; z++) line.add(point(AISLE - .5, z + .5));
        return line;
    }

    private static FeastFloor hall() {
        return new FeastFloor(0, 0, WIDTH, HEIGHT, FeastFloorTest::open, line());
    }

    private static List<Location> chairs() {
        List<Location> chairs = new ArrayList<>();
        for (int z : TABLES_Z)
            for (int x : TABLES_X) {
                chairs.add(new Location(null, x + 0.5, 64.5, z - 0.5, 0, 0));
                chairs.add(new Location(null, x + 0.5, 64.5, z + 1.5, 180, 0));
                chairs.add(new Location(null, x - 0.5, 64.5, z + 0.5, -90, 0));
                chairs.add(new Location(null, x + 1.5, 64.5, z + 0.5, 90, 0));
            }
        for (int x : TABLES_X) chairs.add(new Location(null, x + .5, 64.5, HEIGHT - .5, 0, 0));
        return chairs;
    }

    private static void assertWalkable(Location from, List<Location> route) {
        Location previous = from;
        for (Location next : route) {
            double length = previous.toVector().distance(next.toVector());
            // Block-centre rounding may lengthen a split leg by up to one block.
            assertTrue(length <= FeastFloor.MAX_LEG + 1, "Leg too long: " + route);
            for (double walked = 0; walked <= length; walked += 0.1) {
                double part = length == 0 ? 0 : walked / length;
                double x = previous.getX() + (next.getX() - previous.getX()) * part;
                double z = previous.getZ() + (next.getZ() - previous.getZ()) * part;
                assertTrue(
                        open((int) Math.floor(x), (int) Math.floor(z)),
                        "Through furniture at " + x + "," + z + ": " + route);
            }
            previous = next;
        }
    }

    @Test
    void everyChairIsReachedAndLeftWithoutTouchingFurniture() {
        FeastFloor floor = hall();
        for (Location chair : chairs())
            for (long guest = 0; guest < 20; guest++) {
                Location behind = FeastRoutes.approach(chair, 64, floor);
                assertEquals(
                        1,
                        behind.clone().add(0, 0.5, 0).toVector().distance(chair.toVector()),
                        1e-9);
                List<Location> in = floor.route(COUNTER, behind, guest);
                assertEquals(behind, in.getLast());
                assertWalkable(COUNTER, in);
                List<Location> out = floor.route(behind, ENTRANCE, guest);
                assertEquals(ENTRANCE, out.getLast());
                assertWalkable(behind, out);
            }
    }

    @Test
    void leavingGuestsPassTheWaitingLineOnItsFreeSide() {
        FeastFloor floor = hall();
        for (Location chair : chairs()) {
            if (chair.getZ() < DIVIDER) continue;
            for (long guest = 0; guest < 20; guest++) {
                Location previous = FeastRoutes.approach(chair, 64, floor);
                for (Location next : floor.route(previous, ENTRANCE, guest)) {
                    // Where does this leg cross the planted divider between the two halls?
                    if (previous.getZ() > (DIVIDER + .5) && next.getZ() <= (DIVIDER + .5)) {
                        double part =
                                (previous.getZ() - (DIVIDER + .5))
                                        / (previous.getZ() - next.getZ());
                        double x = previous.getX() + (next.getX() - previous.getX()) * part;
                        assertTrue(x >= AISLE + 1, "Through the waiting line at x=" + x);
                    }
                    previous = next;
                }
            }
        }
    }

    @Test
    void guestsTakeDifferentWaysButEachKeepsItsOwn() {
        FeastFloor floor = hall();
        Location seat = point(2.5, 5.5);
        Set<List<Location>> ways = new HashSet<>();
        for (long guest = 0; guest < 40; guest++) {
            List<Location> way = floor.route(COUNTER, seat, guest);
            assertEquals(way, floor.route(COUNTER, seat, guest));
            ways.add(way);
        }
        assertTrue(ways.size() >= 4, "Only " + ways.size() + " different ways");
    }

    @Test
    void unreachableRoomsAreLeftToTheNativePathfinder() {
        // Column 2 is a wall without a door.
        var floor = new FeastFloor(0, 0, 5, 5, (x, z) -> x != 2, List.of());
        assertEquals(List.of(), floor.route(point(0.5, 0.5), point(4.5, 4.5), 1));
        assertEquals(List.of(), floor.route(point(0.5, 0.5), point(40.5, 4.5), 1));
        assertEquals(List.of(point(1.5, 4.5)), floor.route(point(1.5, 3.5), point(1.5, 4.5), 1));
    }
}
