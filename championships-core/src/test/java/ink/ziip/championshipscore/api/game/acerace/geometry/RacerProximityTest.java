package ink.ziip.championshipscore.api.game.acerace.geometry;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.acerace.geometry.RacerProximity.Pair;
import ink.ziip.championshipscore.api.game.acerace.geometry.RacerProximity.Position;

import org.junit.jupiter.api.Test;

import java.util.*;

class RacerProximityTest {
    @Test
    void inclusiveRangeAndCanonicalDirection() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2), world = new UUID(0, 3);
        var origin = new Position(a, world, -8, 0, 0);
        assertEquals(
                Set.of(new Pair(b, a)),
                RacerProximity.nearby(List.of(origin, new Position(b, world, 0, 0, 0))));
        assertTrue(
                RacerProximity.nearby(List.of(origin, new Position(b, world, 0, 0.001, 0)))
                        .isEmpty());
        assertTrue(RacerProximity.nearby(List.of(origin, new Position(b, b, -8, 0, 0))).isEmpty());
    }

    @Test
    void compactUnsortedPackStillChecksHeightAndDiagonalDistance() {
        var world = new UUID(1, 2);
        var a = new Position(new UUID(0, 1), world, 8, 0, 8);
        var b = new Position(new UUID(0, 2), world, 0, 0, 0);
        var c = new Position(new UUID(0, 3), world, 8, 0, 0);
        var d = new Position(new UUID(0, 4), world, 8, 9, 0);
        assertEquals(
                Set.of(new Pair(a.id(), c.id()), new Pair(b.id(), c.id())),
                RacerProximity.nearby(List.of(a, b, c, d)));
    }

    @Test
    void matchesExhaustivePairsOnBothAxesAndAcrossWorlds() {
        Random random = new Random(17);
        for (int n = 0; n <= 100; n++) {
            List<Position> points = new ArrayList<>();
            Set<Pair> expected = new HashSet<>();
            for (int i = 0; i < n; i++) {
                var a =
                        new Position(
                                new UUID(0, i),
                                new UUID(1, i % 2),
                                random.nextGaussian() * (n % 2 == 0 ? 100 : 3),
                                random.nextGaussian() * 4,
                                random.nextGaussian() * (n % 2 == 0 ? 3 : 100));
                for (var b : points) {
                    double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
                    if (a.world().equals(b.world()) && dx * dx + dy * dy + dz * dz <= 64)
                        expected.add(new Pair(a.id(), b.id()));
                }
                points.add(a);
            }
            assertEquals(expected, RacerProximity.nearby(points));
        }
    }
}
