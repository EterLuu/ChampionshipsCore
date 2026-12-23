package ink.ziip.championshipscore.games.craftingfeast.geometry;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

class FeastFloorTest {
    /** The Manor hall from the front door (top) to the bar; x starts at 3 and z at 2. */
    private static final String[] HALL = {
        ".######...#...............#......#...",
        ".######.......#.......#.............#",
        ".......##.###...........###.##..#.#..",
        ".........#.................#.........",
        "################.....################",
        "##........#...#.......#...#........##",
        "#...................................#",
        "#...................................#",
        "#...#....#....#.......#....#....#...#",
        "#..###..###..###.....###..###..###..#",
        "#...#....#....#.......#....#....#...#",
        "#...................................#",
        "#...................................#",
        "##.#.#.####.#.##.....##.#.####.#.#.##",
        "#.#############.......#############.#",
        "##.#.##.#.#.##.#.....#.##.#.#.##.#.##",
        "#...................................#",
        "#...................................#",
        "#...#....#....#.......#....#....#...#",
        "#..###..###..###.....###..###..###..#",
        "#...#....#....#.......#....#....#...#",
        "#...................................#",
        "#...................................#",
        "#...................................#",
        "##....#.#.#.#.#.......#.#.#.#.#....##",
        "#....###########################....#",
    };

    private static final int MIN_X = 3;
    private static final int MIN_Z = 2;
    private static final Location ENTRANCE = point(21.5, 2.5);
    private static final Location COUNTER = point(21.5, 26.5);
    private static final int[] TABLES_X = {7, 12, 17, 25, 30, 35};

    private static Location point(double x, double z) {
        return new Location(null, x, 64, z);
    }

    private static boolean open(int x, int z) {
        int row = z - MIN_Z;
        int column = x - MIN_X;
        return row >= 0
                && row < HALL.length
                && column >= 0
                && column < HALL[row].length()
                && HALL[row].charAt(column) == '.';
    }

    /** Two files: down the middle first, then back along the left. */
    private static List<Location> line() {
        List<Location> line = new ArrayList<>(List.of(COUNTER));
        for (int z = 24; z >= 12; z -= 2) line.add(point(21.5, z + 0.5));
        for (int z = 12; z <= 24; z += 2) line.add(point(19.5, z + 0.5));
        return line;
    }

    private static FeastFloor hall() {
        return new FeastFloor(
                MIN_X, MIN_Z, HALL[0].length(), HALL.length, FeastFloorTest::open, line());
    }

    private static List<Location> chairs() {
        List<Location> chairs = new ArrayList<>();
        for (int z : new int[] {11, 21})
            for (int x : TABLES_X) {
                chairs.add(new Location(null, x + 0.5, 64.5, z - 0.5, 0, 0));
                chairs.add(new Location(null, x + 0.5, 64.5, z + 1.5, 180, 0));
                chairs.add(new Location(null, x - 0.5, 64.5, z + 0.5, -90, 0));
                chairs.add(new Location(null, x + 1.5, 64.5, z + 0.5, 90, 0));
            }
        for (int x = 9; x <= 17; x += 2) chairs.add(new Location(null, x + .5, 64.5, 26.5, 0, 0));
        for (int x = 25; x <= 33; x += 2) chairs.add(new Location(null, x + .5, 64.5, 26.5, 0, 0));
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
            if (chair.getZ() < 18) continue;
            for (long guest = 0; guest < 20; guest++) {
                Location previous = FeastRoutes.approach(chair, 64, floor);
                for (Location next : floor.route(previous, ENTRANCE, guest)) {
                    // Where does this leg cross the planted divider between the two halls?
                    if (previous.getZ() > 16.5 && next.getZ() <= 16.5) {
                        double part = (previous.getZ() - 16.5) / (previous.getZ() - next.getZ());
                        double x = previous.getX() + (next.getX() - previous.getX()) * part;
                        assertTrue(x >= 22, "Through the waiting line at x=" + x);
                    }
                    previous = next;
                }
            }
        }
    }

    @Test
    void guestsTakeDifferentWaysButEachKeepsItsOwn() {
        FeastFloor floor = hall();
        Location seat = point(9.5, 21.5);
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
