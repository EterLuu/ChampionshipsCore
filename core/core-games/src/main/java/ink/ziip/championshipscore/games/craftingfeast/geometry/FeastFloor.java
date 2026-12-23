package ink.ziip.championshipscore.games.craftingfeast.geometry;

import org.bukkit.Location;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.PriorityQueue;

/**
 * The walkable floor of one restaurant and the way guests cross it. Routes keep a little distance
 * from furniture, go round the waiting line instead of through it, keep to the right where people
 * meet in a narrow passage, and differ slightly from guest to guest. The native pathfinder only has
 * to walk the short legs between the returned points.
 */
public final class FeastFloor {
    /** Legs stay short enough that the native pathfinder cannot choose another way round. */
    static final double MAX_LEG = 4;

    private static final double FURNITURE_COST = 0.6;
    private static final double LINE_COST = 3;
    private static final double BESIDE_LINE_COST = 0.6;
    private static final double WANDER_COST = 0.5;
    private static final double WRONG_SIDE_COST = 0.15;

    /** A passage this wide or narrower, in blocks, has a right-hand side. */
    private static final int PASSAGE = 6;

    private static final int[][] STEPS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    /** Whether a guest can stand in the block column at these world coordinates. */
    @FunctionalInterface
    public interface Standable {
        boolean test(int x, int z);
    }

    private final int minX;
    private final int minZ;
    private final int width;
    private final int depth;
    private final boolean[] open;
    private final double[] cost;

    /**
     * @param line where guests wait; other guests walk around these spots
     */
    public FeastFloor(
            int minX,
            int minZ,
            int width,
            int depth,
            Standable standable,
            Collection<Location> line) {
        this.minX = minX;
        this.minZ = minZ;
        this.width = width;
        this.depth = depth;
        open = new boolean[width * depth];
        cost = new double[width * depth];
        for (int x = 0; x < width; x++)
            for (int z = 0; z < depth; z++)
                open[z * width + x] = standable.test(minX + x, minZ + z);
        for (int x = 0; x < width; x++)
            for (int z = 0; z < depth; z++)
                cost[z * width + x] = 1 + (besideFurniture(x, z) ? FURNITURE_COST : 0);
        for (Location spot : line) {
            int x = spot.getBlockX() - minX;
            int z = spot.getBlockZ() - minZ;
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    if (inside(x + dx, z + dz))
                        cost[(z + dz) * width + x + dx] +=
                                dx == 0 && dz == 0 ? LINE_COST : BESIDE_LINE_COST;
        }
    }

    public boolean standable(Location point) {
        return isOpen(point.getBlockX() - minX, point.getBlockZ() - minZ);
    }

    /**
     * The points to walk through from {@code from} to {@code to}, ending exactly at {@code to}.
     * Empty when the floor offers no way, so the caller can leave it to the native pathfinder.
     *
     * @param wander the guest's own seed; equal seeds take equal routes
     */
    public List<Location> route(Location from, Location to, long wander) {
        int start = nearestOpen(from);
        int goal = nearestOpen(to);
        if (start < 0 || goal < 0) return List.of();
        List<Integer> cells = search(start, goal, wander);
        if (cells.isEmpty()) return List.of();
        List<Location> points = new ArrayList<>();
        int anchor = 0;
        for (int i = 1; i < cells.size(); i++) {
            boolean last = i == cells.size() - 1;
            if (!last && direct(cells, anchor, i + 1, wander)) continue;
            addLeg(points, centre(cells.get(anchor), to), centre(cells.get(i), to));
            anchor = i;
        }
        if (!points.isEmpty()) points.removeLast();
        points.add(to.clone());
        return points;
    }

    private void addLeg(List<Location> points, Location from, Location to) {
        int legs = Math.max(1, (int) Math.ceil(from.toVector().distance(to.toVector()) / MAX_LEG));
        for (int leg = 1; leg < legs; leg++) {
            Location step = from.clone().add(to.clone().subtract(from).multiply(1.0 * leg / legs));
            // Native navigation finishes at a block centre, not a fractional coordinate.
            step.setX(step.getBlockX() + 0.5);
            step.setZ(step.getBlockZ() + 0.5);
            points.add(step);
        }
        points.add(to);
    }

    private List<Integer> search(int start, int goal, long wander) {
        record Node(int cell, double estimate) {}
        double[] best = new double[open.length];
        int[] previous = new int[open.length];
        Arrays.fill(best, Double.POSITIVE_INFINITY);
        Arrays.fill(previous, -1);
        PriorityQueue<Node> frontier =
                new PriorityQueue<>(
                        Comparator.comparingDouble(Node::estimate).thenComparingInt(Node::cell));
        best[start] = 0;
        frontier.add(new Node(start, distance(start, goal)));
        boolean[] done = new boolean[open.length];
        while (!frontier.isEmpty()) {
            int cell = frontier.remove().cell();
            if (cell == goal) break;
            if (done[cell]) continue;
            done[cell] = true;
            int x = cell % width;
            int z = cell / width;
            for (int[] step : STEPS) {
                int nx = x + step[0];
                int nz = z + step[1];
                // No squeezing diagonally past a corner.
                if (!isOpen(nx, nz) || !isOpen(nx, z) || !isOpen(x, nz)) continue;
                int next = nz * width + nx;
                double length = Math.hypot(step[0], step[1]);
                double total =
                        best[cell]
                                + length
                                        * (cost[next]
                                                + wander(next, wander)
                                                + wrongSide(nx, nz, step[0], step[1]));
                if (total >= best[next]) continue;
                best[next] = total;
                previous[next] = cell;
                frontier.add(new Node(next, total + distance(next, goal)));
            }
        }
        if (Double.isInfinite(best[goal])) return List.of();
        Deque<Integer> cells = new ArrayDeque<>();
        for (int cell = goal; cell >= 0; cell = previous[cell]) cells.addFirst(cell);
        return List.copyOf(cells);
    }

    /** Extra cost of walking on the left of a narrow passage. */
    private double wrongSide(int x, int z, int dx, int dz) {
        if (dx != 0 && dz != 0) return 0;
        int right = clearance(x, z, -dz, dx);
        int left = clearance(x, z, dz, -dx);
        return right + left + 1 <= PASSAGE ? WRONG_SIDE_COST * Math.max(0, right - left) : 0;
    }

    private int clearance(int x, int z, int dx, int dz) {
        int blocks = 0;
        while (blocks < PASSAGE && isOpen(x + dx * (blocks + 1), z + dz * (blocks + 1))) blocks++;
        return blocks;
    }

    /** A straight line may replace the found cells unless it is blocked or clearly worse. */
    private boolean direct(List<Integer> cells, int from, int to, long wander) {
        double found = 0;
        for (int i = from + 1; i <= to; i++)
            found +=
                    distance(cells.get(i - 1), cells.get(i))
                            * (cost[cells.get(i)] + wander(cells.get(i), wander));
        int start = cells.get(from);
        int end = cells.get(to);
        double length = distance(start, end);
        int samples = Math.max(1, (int) Math.ceil(length * 4));
        double straight = 0;
        for (int i = 1; i <= samples; i++) {
            double x = start % width + 0.5 + (end % width - start % width) * (double) i / samples;
            double z = start / width + 0.5 + (end / width - start / width) * (double) i / samples;
            for (double side : new double[] {-0.35, 0.35})
                if (!isOpen((int) Math.floor(x + side), (int) Math.floor(z + side))
                        || !isOpen((int) Math.floor(x + side), (int) Math.floor(z - side)))
                    return false;
            int cell = (int) z * width + (int) x;
            straight += length / samples * (cost[cell] + wander(cell, wander));
        }
        return straight <= found * 1.1;
    }

    private int nearestOpen(Location point) {
        int x = point.getBlockX() - minX;
        int z = point.getBlockZ() - minZ;
        int best = -1;
        double closest = Double.POSITIVE_INFINITY;
        for (int nx = x - 2; nx <= x + 2; nx++)
            for (int nz = z - 2; nz <= z + 2; nz++) {
                double distance = Math.hypot(nx - x, nz - z);
                if (!isOpen(nx, nz) || distance >= closest) continue;
                closest = distance;
                best = nz * width + nx;
            }
        return best;
    }

    private Location centre(int cell, Location like) {
        return new Location(
                like.getWorld(), minX + cell % width + 0.5, like.getY(), minZ + cell / width + 0.5);
    }

    private double distance(int a, int b) {
        return Math.hypot(a % width - b % width, a / width - b / width);
    }

    private boolean besideFurniture(int x, int z) {
        for (int[] step : STEPS) if (!isOpen(x + step[0], z + step[1])) return true;
        return false;
    }

    private boolean inside(int x, int z) {
        return x >= 0 && z >= 0 && x < width && z < depth;
    }

    private boolean isOpen(int x, int z) {
        return inside(x, z) && open[z * width + x];
    }

    /** A repeatable whim per guest and 3x3 patch of floor, so different guests take other ways. */
    private double wander(int cell, long seed) {
        long hash = seed ^ (cell % width / 3 * 73_856_093L) ^ (cell / width / 3 * 19_349_663L);
        hash = (hash ^ (hash >>> 33)) * 0xff51afd7ed558ccdL;
        hash = (hash ^ (hash >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return WANDER_COST * ((hash >>> 40) & 0xff) / 255;
    }
}
