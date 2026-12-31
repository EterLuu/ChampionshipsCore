package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import static org.bukkit.block.BlockFace.*;

import ink.ziip.championshipscore.core.config.location.BlockBox;

import org.bukkit.block.BlockFace;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.*;

/**
 * Collision and visibility in source coordinates. The scene supplies block-local collision boxes.
 */
public final class ParkSurvey {
    private static final int EXPOSURE_RADIUS = 12, EXPOSURE_SAMPLES = 48;
    private static final double MIN_EXPOSURE = .05, MAX_EXPOSURE = .45;
    // A button on the ground of an open path is found by walking, not by searching.
    private static final double MAX_FLOOR_EXPOSURE = .3;
    private static final double REACH = 4, MIN_COSINE = .15, EYE = 1.62, HEIGHT = 1.8, STEP = 1.2;
    private static final List<BlockFace> SIDES = List.of(NORTH, EAST, SOUTH, WEST);
    static final List<BlockFace> FACES = List.of(NORTH, EAST, SOUTH, WEST, UP, DOWN);

    public interface Scene {
        Shape read(int x, int y, int z);

        boolean clear(Vector eye, Vector target);
    }

    public record Shape(boolean air, Set<BlockFace> sturdy, Collection<BoundingBox> boxes) {
        public static final Shape AIR = new Shape(true, Set.of(), List.of());
    }

    /** Normal points away from the support. An unpressed button protrudes two sixteenths. */
    public record Spot(Cell cell, BlockFace normal, BlockFace facing) {
        public Vector target() {
            return new Vector(cell.x() + .5, cell.y() + .5, cell.z() + .5)
                    .subtract(normal.getDirection().multiply(.375));
        }
    }

    private static final class Floor {
        final int x, z;
        final double y;
        boolean reached;

        Floor(int x, double y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private final class Column {
        final Shape[] blocks = new Shape[area.maxBlockY() - area.minBlockY() + 3];
        final List<Floor> floors = new ArrayList<>();

        Shape at(int y) {
            return blocks[y - area.minBlockY() + 1];
        }

        // Sweep the centred footprint up to the edge shared with (dx,dz), or stay put for (0,0).
        boolean free(double low, double high, int dx, int dz) {
            if (high > area.maxBlockY() + 2) return false;
            double x0 = dx < 0 ? 0 : .2, x1 = dx > 0 ? 1 : .8;
            double z0 = dz < 0 ? 0 : .2, z1 = dz > 0 ? 1 : .8;
            // Walls and fences extend above their cell.
            for (int y = Math.max(area.minBlockY() - 1, (int) Math.floor(low) - 1); y < high; y++)
                for (var box : at(y).boxes)
                    if (box.getMaxY() + y > low
                            && box.getMinY() + y < high
                            && box.getMaxX() > x0
                            && box.getMinX() < x1
                            && box.getMaxZ() > z0
                            && box.getMinZ() < z1) return false;
            return true;
        }

        void floors(int x, int z) {
            for (int y = area.minBlockY() - 1; y <= area.maxBlockY(); y++) {
                for (var box : at(y).boxes) {
                    double top = y + box.getMaxY();
                    if (top < area.minBlockY()
                            || top >= area.maxBlockY() + 1
                            || box.getMaxX() <= .2
                            || box.getMinX() >= .8
                            || box.getMaxZ() <= .2
                            || box.getMinZ() >= .8
                            || !free(top, top + HEIGHT, 0, 0)) continue;
                    if (floors.stream().noneMatch(f -> f.y == top))
                        floors.add(new Floor(x, top, z));
                }
            }
        }
    }

    private final Scene scene;
    private final BlockBox area, entrance;
    private final ParkGarden park;
    private final Column[][] columns;
    private final List<Spot> candidates = new ArrayList<>();
    private final List<Vector> eyes = new ArrayList<>();
    private final List<Vector> nearby = new ArrayList<>();
    private int cursor;

    public ParkSurvey(ParkGarden park, BlockBox entrance, Scene scene) {
        this.park = park;
        this.area = park.area();
        this.entrance = entrance;
        this.scene = scene;
        columns =
                new Column[area.maxBlockX() - area.minBlockX() + 3]
                        [area.maxBlockZ() - area.minBlockZ() + 3];
    }

    private Column column(int x, int z) {
        return columns[x - area.minBlockX() + 1][z - area.minBlockZ() + 1];
    }

    /** Snapshot a slice, including one border column on each side, then survey the snapshot. */
    public boolean scan() {
        int depth = columns[0].length, size = columns.length * depth;
        if (cursor == size * 2) return true;
        int slice = Math.clamp(size / 32, 1, 24);
        for (int end = Math.min(cursor + slice, size * 2); cursor < end; cursor++) {
            int i = cursor % size / depth, j = cursor % depth;
            int x = area.minBlockX() + i - 1, z = area.minBlockZ() + j - 1;
            if (cursor < size) {
                Column c = columns[i][j] = new Column();
                for (int y = 0; y < c.blocks.length; y++)
                    c.blocks[y] = scene.read(x, area.minBlockY() + y - 1, z);
                if (area.containsColumn(x, z)) c.floors(x, z);
            } else if (area.containsColumn(x, z)) {
                candidates(x, z);
            }
        }
        if (cursor < size * 2) return false;
        flood();
        return true;
    }

    private boolean step(Floor from, Floor to) {
        if (to.y - from.y > STEP) return false;
        int dx = to.x - from.x, dz = to.z - from.z;
        double high = Math.max(from.y, to.y);
        double head = high + HEIGHT;
        // Lift at the start, sweep across both half-columns, then drop at the target.
        var start = column(from.x, from.z);
        var end = column(to.x, to.z);
        double lift = to.y - from.y > .6 ? from.y + STEP + HEIGHT : head;
        return start.free(from.y, lift, 0, 0)
                && end.free(to.y, head, 0, 0)
                && start.free(high, head, dx, dz)
                && end.free(high, head, -dx, -dz);
    }

    private void flood() {
        var queue = new ArrayDeque<Floor>();
        for (var spawn : park.spawns()) {
            var p = spawn.toVector();
            for (var f : column(p.getBlockX(), p.getBlockZ()).floors)
                if (!f.reached && f.y == p.getY()) {
                    f.reached = true;
                    queue.add(f);
                }
        }
        while (!queue.isEmpty()) {
            Floor f = queue.remove();
            for (var face : SIDES)
                for (var next : column(f.x + face.getModX(), f.z + face.getModZ()).floors)
                    if (!next.reached && step(f, next)) {
                        next.reached = true;
                        queue.add(next);
                    }
        }
        // Spatial order keeps evenly spaced exposure samples independent of spawn order.
        for (var row : columns)
            for (var c : row)
                for (var f : c.floors)
                    if (f.reached) eyes.add(new Vector(f.x + .5, f.y + EYE, f.z + .5));
    }

    boolean reached(int x, double y, int z) {
        return column(x, z).floors.stream().anyMatch(f -> f.reached && f.y == y);
    }

    boolean reachesExit() {
        var exit = park.exit();
        for (int x = exit.minBlockX(); x <= exit.maxBlockX(); x++)
            if (reached(x, exit.minBlockY(), exit.minBlockZ() - 1)) return true;
        return false;
    }

    private void candidates(int x, int z) {
        for (int y = area.minBlockY(); y <= area.maxBlockY(); y++) {
            if (!column(x, z).at(y).air) continue;
            for (var face : FACES) {
                int sx = x - face.getModX(), sy = y - face.getModY(), sz = z - face.getModZ();
                if (column(sx, sz).at(sy).sturdy.contains(face)
                        && !entrance.contains(sx, sy, sz)
                        && !park.exit().contains(sx, sy, sz))
                    candidates.add(
                            new Spot(new Cell(x, y, z), face, face.getModY() == 0 ? face : NORTH));
            }
        }
    }

    public List<Spot> candidates(Random random) {
        var spots = new ArrayList<>(candidates);
        Collections.shuffle(spots, random);
        spots.replaceAll(
                s ->
                        s.normal.getModY() == 0
                                ? s
                                : new Spot(
                                        s.cell, s.normal, SIDES.get(random.nextInt(SIDES.size()))));
        return spots;
    }

    private boolean visible(Vector eye, Vector target, BlockFace normal, double squared) {
        double dot =
                (eye.getX() - target.getX()) * normal.getModX()
                        + (eye.getY() - target.getY()) * normal.getModY()
                        + (eye.getZ() - target.getZ()) * normal.getModZ();
        return dot > 0
                && dot * dot >= MIN_COSINE * MIN_COSINE * squared
                && scene.clear(eye, target);
    }

    public boolean pressable(Spot spot) {
        Vector target = spot.target();
        int count = 0;
        for (var eye : eyes) {
            double squared = eye.distanceSquared(target);
            if (squared <= REACH * REACH
                    && visible(eye, target, spot.normal, squared)
                    && ++count == 2) return true;
        }
        return false;
    }

    public boolean hidden(Spot spot) {
        Vector target = spot.target();
        nearby.clear();
        for (var eye : eyes)
            if (eye.distanceSquared(target) <= EXPOSURE_RADIUS * EXPOSURE_RADIUS) nearby.add(eye);
        int samples = Math.min(nearby.size(), EXPOSURE_SAMPLES), seen = 0;
        double most = (spot.normal == UP ? MAX_FLOOR_EXPOSURE : MAX_EXPOSURE) * samples;
        for (int i = 0; i < samples; i++) {
            var eye = nearby.get((2 * i + 1) * nearby.size() / (2 * samples));
            if (scene.clear(eye, target)) seen++;
            if (seen > most) return false;
        }
        return samples > 0 && seen >= MIN_EXPOSURE * samples;
    }
}
