package ink.ziip.championshipscore.api.game.acerace.geometry;

import java.util.*;

/** Broad-phase sweep over the wider horizontal axis, followed by the exact 3D distance test. */
public final class RacerProximity {
    private static final double RANGE = 8;

    private RacerProximity() {}

    public record Position(UUID id, UUID world, double x, double y, double z) {}

    public record Pair(UUID first, UUID second) {
        public Pair {
            if (first.compareTo(second) > 0) {
                UUID swap = first;
                first = second;
                second = swap;
            }
        }

        public boolean contains(UUID id) {
            return first.equals(id) || second.equals(id);
        }
    }

    public static Set<Pair> nearby(List<Position> racers) {
        if (racers.size() < 2) return new HashSet<>();
        var points = racers.toArray(Position[]::new);
        double minX = points[0].x, maxX = minX, minZ = points[0].z, maxZ = minZ;
        for (Position point : points) {
            minX = Math.min(minX, point.x);
            maxX = Math.max(maxX, point.x);
            minZ = Math.min(minZ, point.z);
            maxZ = Math.max(maxZ, point.z);
        }
        boolean byX = maxX - minX >= maxZ - minZ;
        // Sorting cannot discard a single pair inside one range-wide starting pack.
        boolean spread = (byX ? maxX - minX : maxZ - minZ) > RANGE;
        int n = points.length;
        Set<Pair> nearby = HashSet.newHashSet(spread ? n : n * (n - 1) / 2);
        if (spread)
            Arrays.sort(
                    points,
                    byX
                            ? Comparator.comparingDouble(Position::x)
                            : Comparator.comparingDouble(Position::z));
        for (int i = 0; i < points.length; i++) {
            Position a = points[i];
            for (int j = i + 1; j < points.length; j++) {
                Position b = points[j];
                double dx = b.x - a.x, dz = b.z - a.z;
                if ((byX ? dx : dz) > RANGE) break;
                double dy = b.y - a.y;
                if (dx * dx + dy * dy + dz * dz <= RANGE * RANGE && a.world.equals(b.world))
                    nearby.add(new Pair(a.id, b.id));
            }
        }
        return nearby;
    }
}
