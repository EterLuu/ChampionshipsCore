package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import static org.bukkit.block.BlockFace.*;
import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.games.iamnotarobot.CourseFixture;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkSurvey.Shape;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkSurvey.Spot;

import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;

import java.util.*;
import java.util.function.BiPredicate;

class ParkSurveyTest implements ParkSurvey.Scene {
    private static final Shape CUBE =
            new Shape(
                    false,
                    Set.copyOf(ParkSurvey.FACES),
                    List.of(new BoundingBox(0, 0, 0, 1, 1, 1)));
    private static final Shape WATER = new Shape(false, Set.of(), List.of());
    private static final Shape SLAB = shape(.5);
    private static final Shape FENCE = shape(1.5);
    private final Map<Cell, Shape> blocks = new HashMap<>();
    private BiPredicate<Vector, Vector> sight = (eye, target) -> true;
    private int reads, rays;

    private static Shape shape(double height) {
        return new Shape(false, Set.of(), List.of(new BoundingBox(0, 0, 0, 1, height, 1)));
    }

    @Override
    public Shape read(int x, int y, int z) {
        reads++;
        return blocks.getOrDefault(new Cell(x, y, z), y == 0 ? CUBE : Shape.AIR);
    }

    @Override
    public boolean clear(Vector eye, Vector target) {
        rays++;
        return sight.test(eye, target);
    }

    private ParkSurvey scan(int width, int depth) {
        var park =
                new ParkGarden(
                        new BlockBox(new Vector(0, 1, 0), new Vector(width - 1, 6, depth - 1)),
                        new BlockBox(new Vector(0, 1, depth), new Vector(0, 3, depth)),
                        List.of(new ConfiguredLocation(null, .5, 1, .5, 0, 0)));
        var survey =
                new ParkSurvey(
                        park, new BlockBox(new Vector(0, 1, -1), new Vector(0, 3, -1)), this);
        while (!survey.scan()) {}
        return survey;
    }

    @Test
    void flatParkSnapshotIsSlicedAndUsesOnlyTheMargin(TestReporter report) {
        var course = CourseFixture.course();
        long start = System.nanoTime();
        var survey = new ParkSurvey(course.park(), course.joint().exit(), this);
        assertFalse(survey.scan());
        assertTrue(reads > 0 && reads < 41 * 13 * 58);
        while (!survey.scan()) {}
        assertEquals(43 * 15 * 60, reads);
        assertEquals(0, rays);
        assertTrue(survey.reachesExit());
        assertTrue(survey.reached(-11, 1, 140));
        sight = (eye, target) -> eye.distanceSquared(target) <= 25;
        long count =
                survey.candidates(new Random(42)).stream()
                        .filter(survey::pressable)
                        .filter(survey::hidden)
                        .limit(40)
                        .count();
        report.publishEntry(
                "synthetic park milliseconds", Double.toString((System.nanoTime() - start) / 1e6));
        assertEquals(40, count);
        assertTrue(rays <= 40 * (48 + 2));
    }

    @Test
    void stepsRequireHeadroomAndDropsRequireAClearTargetColumn() {
        blocks.put(new Cell(0, 1, 1), CUBE);
        assertTrue(scan(1, 3).reachesExit());
        blocks.put(new Cell(0, 3, 0), CUBE);
        assertFalse(scan(1, 3).reached(0, 2, 1));
        blocks.remove(new Cell(0, 3, 0));
        blocks.put(new Cell(0, 3, 2), CUBE);
        assertFalse(scan(1, 3).reachesExit());
        blocks.clear();
        blocks.put(new Cell(0, 1, 1), FENCE);
        assertFalse(scan(1, 3).reached(0, 2.5, 1));
        assertFalse(scan(1, 3).reachesExit());
    }

    @Test
    void slabAndStairTreadsAreRealFloorsButASweptBodyCannotClipARail() {
        blocks.put(new Cell(0, 1, 1), SLAB);
        blocks.put(
                new Cell(0, 1, 2),
                new Shape(
                        false,
                        Set.of(),
                        List.of(
                                new BoundingBox(0, 0, 0, 1, .5, 1),
                                new BoundingBox(0, .5, .5, 1, 1, 1))));
        blocks.put(new Cell(0, 1, 3), FENCE);
        var survey = scan(1, 5);
        assertTrue(survey.reached(0, 1.5, 1));
        assertTrue(survey.reached(0, 2, 2));
        assertTrue(survey.reached(0, 2.5, 3));
        assertTrue(survey.reachesExit());
        blocks.put(
                new Cell(0, 2, 1),
                new Shape(false, Set.of(), List.of(new BoundingBox(0, 0, .9, 1, 1, 1))));
        assertFalse(scan(1, 5).reachesExit());
    }

    @Test
    void sealedCourtyardAndBasinWithoutAFloorAreNotReachable() {
        for (int x = 1; x <= 3; x++)
            for (int z = 1; z <= 3; z++) {
                if (x == 2 && z == 2) continue;
                blocks.put(new Cell(x, 1, z), CUBE);
                blocks.put(new Cell(x, 2, z), CUBE);
            }
        blocks.put(new Cell(4, 0, 4), WATER);
        blocks.put(new Cell(4, 1, 4), WATER);
        var survey = scan(5, 5);
        assertFalse(survey.reached(2, 1, 2));
        assertFalse(survey.reached(4, 1, 4));
        assertTrue(survey.reachesExit());
    }

    @Test
    void onlyPlainAirOnStableNonGateFacesIsConsidered() {
        blocks.put(new Cell(1, 1, 1), CUBE);
        blocks.put(new Cell(1, 4, 1), CUBE);
        blocks.put(new Cell(0, 1, -1), CUBE);
        blocks.put(new Cell(0, 1, 3), CUBE);
        blocks.put(new Cell(2, 1, 1), WATER);
        var spots = scan(3, 3).candidates(new Random(8));
        assertTrue(spots.contains(new Spot(new Cell(0, 1, 1), WEST, WEST)));
        assertTrue(spots.stream().anyMatch(s -> s.normal() == UP && s.facing().getModY() == 0));
        assertTrue(spots.stream().anyMatch(s -> s.normal() == DOWN && s.facing().getModY() == 0));
        assertFalse(spots.stream().anyMatch(s -> s.cell().equals(new Cell(2, 1, 1))));
        assertFalse(spots.contains(new Spot(new Cell(0, 1, 0), SOUTH, SOUTH)));
        assertFalse(spots.contains(new Spot(new Cell(0, 1, 2), NORTH, NORTH)));
    }

    @Test
    void outlinesReachAndFaceAngleAllMatterAndTwoEyesAreRequired() {
        var survey = scan(12, 12);
        Spot wall = new Spot(new Cell(4, 2, 4), EAST, EAST);
        assertEquals(new Vector(4.125, 2.5, 4.5), wall.target());
        sight = (eye, target) -> false;
        assertFalse(survey.pressable(wall));
        sight =
                (eye, target) ->
                        eye.getX() < 4 || eye.getX() > 8 || eye.getX() == 4.5 && eye.getZ() > 7;
        assertFalse(survey.pressable(wall));
        sight = (eye, target) -> eye.getX() == 5.5 && eye.getZ() == 4.5;
        assertFalse(survey.pressable(wall));
        sight = (eye, target) -> eye.getX() == 5.5;
        assertTrue(survey.pressable(wall));
    }

    @Test
    void exposureUsesAnEvenSampleAndInclusiveBounds() {
        var survey = scan(5, 4);
        Spot floor = new Spot(new Cell(2, 1, 2), UP, SOUTH);
        Spot wall = new Spot(new Cell(2, 2, 2), EAST, EAST);
        for (int visible : List.of(0, 1, 6, 7, 9, 10, 20)) {
            sight = (eye, target) -> rays <= visible;
            rays = 0;
            assertEquals(visible >= 1 && visible <= 6, survey.hidden(floor));
            rays = 0;
            assertEquals(visible >= 1 && visible <= 9, survey.hidden(wall));
        }
        rays = 0;
        var sampled = new HashSet<Double>();
        sight =
                (eye, target) -> {
                    sampled.add(eye.getX());
                    return false;
                };
        assertFalse(scan(20, 20).hidden(new Spot(new Cell(10, 1, 10), UP, EAST)));
        assertEquals(48, rays);
        assertTrue(sampled.size() > 15);
    }
}
