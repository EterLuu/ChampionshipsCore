package ink.ziip.championshipscore.api.game.acerace.geometry;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.acerace.geometry.RacerProximity.Position;

import org.junit.jupiter.api.Test;

import java.util.*;

class RacerProximityTest {
    private record Pair(UUID a, UUID b) {
        Pair {
            if (a.compareTo(b) > 0) {
                UUID temp = a;
                a = b;
                b = temp;
            }
        }
    }

    private static Position point(UUID id, UUID world, double x, double y, double z) {
        return new Position(id, world, x, y, z, false);
    }

    private static Set<Pair> nearby(List<Position> positions) {
        var pairs = new HashSet<Pair>();
        var proximity =
                new RacerProximity(
                        (viewer, target, name, entity) -> {
                            assertTrue(name && entity);
                            pairs.add(new Pair(viewer, target));
                        });
        proximity.update(positions);
        return pairs;
    }

    @Test
    void onlyChangedViewsArePublishedAndRiptideNeverSuppressesTheReverseDirection() {
        UUID a = new UUID(1, 1), b = new UUID(2, 2), world = new UUID(0, 0);
        var one = point(a, world, 0, 0, 0);
        var two = point(b, world, 0, 0, 1);
        List<String> events = new ArrayList<>();
        var proximity =
                new RacerProximity(
                        (viewer, target, name, entity) ->
                                events.add((viewer.equals(a) ? "a" : "b") + name + entity));
        proximity.update(List.of(one, two));
        assertEquals(List.of("atruetrue", "btruetrue"), events);
        events.clear();
        proximity.update(List.of(two, one));
        assertTrue(events.isEmpty());
        proximity.startRiptide(a);
        proximity.startRiptide(a);
        assertEquals(List.of("atruefalse"), events);
        events.clear();
        proximity.update(List.of(one, two));
        proximity.update(List.of(one, two));
        assertTrue(events.isEmpty());
        proximity.update(List.of(one, two));
        assertEquals(List.of("atruetrue"), events);
        events.clear();
        proximity.update(List.of(one, point(b, b, 0, 0, 1)));
        assertEquals(List.of("afalsefalse", "bfalsefalse"), events);
        events.clear();
        proximity.update(List.of(one, two));
        proximity.forget(b);
        proximity.update(List.of(two, one));
        assertEquals(4, events.size());
        proximity.clear();
        events.clear();
        proximity.update(List.of(one, new Position(b, world, 0, 0, 1, true)));
        assertEquals(List.of("atruetrue", "btruefalse"), events);
    }

    @Test
    void masksSpanMultipleWordsAndReorderingDoesNotResendViews() {
        var players =
                java.util.stream.IntStream.range(0, 130)
                        .mapToObj(i -> point(new UUID(1, i), new UUID(2, 1), 1, 2, 3))
                        .toList();
        var events = new int[2];
        var proximity =
                new RacerProximity((viewer, target, name, entity) -> events[entity ? 0 : 1]++);
        proximity.update(players);
        proximity.update(players.reversed());
        proximity.startRiptide(players.getLast().id());
        assertArrayEquals(new int[] {130 * 129, 129}, events);
    }

    @Test
    void inclusiveRangeAndCanonicalDirection() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2), world = new UUID(0, 3);
        var origin = point(a, world, -8, 0, 0);
        assertEquals(Set.of(new Pair(b, a)), nearby(List.of(origin, point(b, world, 0, 0, 0))));
        assertTrue(nearby(List.of(origin, point(b, world, 0, 0.001, 0))).isEmpty());
        assertTrue(nearby(List.of(origin, point(b, b, -8, 0, 0))).isEmpty());
    }

    @Test
    void compactUnsortedPackStillChecksHeightAndDiagonalDistance() {
        var world = new UUID(1, 2);
        var a = point(new UUID(0, 1), world, 8, 0, 8);
        var b = point(new UUID(0, 2), world, 0, 0, 0);
        var c = point(new UUID(0, 3), world, 8, 0, 0);
        var d = point(new UUID(0, 4), world, 8, 9, 0);
        assertEquals(
                Set.of(new Pair(a.id(), c.id()), new Pair(b.id(), c.id())),
                nearby(List.of(a, b, c, d)));
    }

    @Test
    void matchesExhaustivePairsOnBothAxesAndAcrossWorlds() {
        Random random = new Random(17);
        for (int n = 0; n <= 100; n++) {
            List<Position> points = new ArrayList<>();
            Set<Pair> expected = new HashSet<>();
            for (int i = 0; i < n; i++) {
                var a =
                        point(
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
            assertEquals(expected, nearby(points));
        }
    }
}
