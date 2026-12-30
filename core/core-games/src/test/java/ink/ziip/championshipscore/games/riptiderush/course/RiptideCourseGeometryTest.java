package ink.ziip.championshipscore.games.riptiderush.course;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.riptiderush.support.RiptideTestFixtures;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashSet;

class RiptideCourseGeometryTest {
    private static final World WORLD = world("raft-test");

    @Test
    void resolvesCardinalCourseAndMovingFootprint() {
        RiptideCourseGeometry geometry =
                RiptideCourseGeometry.resolve(new Location(WORLD, 1.5, 65, 1.5), 40, 7, 9);

        assertEquals(0, geometry.stepX());
        assertEquals(1, geometry.stepZ());
        assertEquals(40, geometry.totalSteps());
        assertEquals(10, geometry.levelStep(0, 3));
        assertEquals(20, geometry.levelStep(1, 3));
        assertEquals(30, geometry.levelStep(2, 3));
        assertEquals(1.5D, geometry.lateralOffset(new Location(WORLD, 3, 65, 21.5), 20));
        assertEquals(-1.5D, geometry.lateralOffset(new Location(WORLD, 0, 65, 21.5), 20));
        assertTrue(geometry.containsMovingRaftHorizontally(new Location(WORLD, 2, 65, 12), 10, 0));
        assertFalse(geometry.containsMovingRaftHorizontally(new Location(WORLD, 2, 65, 12), 30, 0));
    }

    @Test
    void rejectsDiagonalTiltedAndInvalidDimensions() {
        var start = new Location(WORLD, 1.5, 65, 1.5);
        assertThrows(
                IllegalArgumentException.class,
                () -> RiptideCourseGeometry.resolve(start, 40, 6, 9));
        assertThrows(
                IllegalArgumentException.class,
                () -> RiptideCourseGeometry.resolve(start, 15, 7, 9));
        start.setPitch(1);
        assertThrows(
                IllegalArgumentException.class,
                () -> RiptideCourseGeometry.resolve(start, 40, 7, 9));
        start.setPitch(0);
        start.setYaw(45);
        assertThrows(
                IllegalArgumentException.class,
                () -> RiptideCourseGeometry.resolve(start, 40, 7, 9));
    }

    @Test
    void teamSpawnsStaySeparatedOnDeckForEveryDirectionAndSupportedMinimumDimension() {
        for (int[] direction : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            for (int[] size : new int[][] {{7, 9}, {3, 3}, {3, 9}, {7, 3}}) {
                var start =
                        RiptideTestFixtures.facing(new Location(WORLD, 1.5, 65, 1.5), direction);
                var geometry = RiptideCourseGeometry.resolve(start, 40, size[0], size[1]);
                var offset = geometry.locationAt(12, 3);
                assertEquals(3, geometry.lateralOffset(offset, 12));
                assertEquals(12, geometry.forwardOffset(offset, 0));
                var positions = new HashSet<Location>();
                for (int index = 0; index < 4; index++) {
                    Location spawn = geometry.teamSpawn(index);
                    assertTrue(positions.add(spawn), "Teammates must have distinct positions");
                    assertEquals(65D, spawn.getY());
                    assertEquals(start.getYaw(), spawn.getYaw());
                    assertEquals(0F, spawn.getPitch());
                    assertTrue(geometry.containsMovingRaftHorizontally(spawn, 0, -0.3D));
                    for (Location other : positions) {
                        if (!spawn.equals(other)) assertTrue(spawn.distanceSquared(other) >= 4D);
                    }
                }
                geometry.teamSpawn(0).add(100D, 100D, 100D);
                assertEquals(start, geometry.centerAt(0), "Spawn locations must be independent");
            }
        }
    }

    private static World world(String name) {
        return (World)
                Proxy.newProxyInstance(
                        World.class.getClassLoader(),
                        new Class<?>[] {World.class},
                        (proxy, method, args) ->
                                switch (method.getName()) {
                                    case "getName" -> name;
                                    case "equals" -> proxy == args[0];
                                    case "hashCode" -> System.identityHashCode(proxy);
                                    case "toString" -> name;
                                    default ->
                                            throw new UnsupportedOperationException(
                                                    method.getName());
                                });
    }

    @Test
    void sixtyFourDistinctRidersFitOnTheStandardDeck() {
        var course = RiptideCourseGeometry.resolve(new Location(WORLD, 1, 65, 1), 40, 7, 9);
        assertTrue(course.spawnCapacity() >= 64);
        var points = new HashSet<Location>();
        for (int i = 0; i < course.spawnCapacity(); i++) {
            var at = course.deckSpawn(i);
            assertTrue(points.add(at));
            assertTrue(course.containsMovingRaftHorizontally(at, 0, -.299999));
        }
    }
}
