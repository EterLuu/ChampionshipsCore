package ink.ziip.championshipscore.core.config.location;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.Collection;

/** Inclusive corners. Fractional origins retain their offset within a block. */
public record BlockBox(Vector min, Vector max) {
    public BlockBox {
        min = min.clone();
        max = max.clone();
        min.checkFinite();
        max.checkFinite();
        if (min.getX() > max.getX() || min.getY() > max.getY() || min.getZ() > max.getZ())
            throw new IllegalArgumentException("Inverted bounds");
    }

    public static BlockBox between(Vector a, Vector b) {
        return new BlockBox(Vector.getMinimum(a, b), Vector.getMaximum(a, b));
    }

    @Override
    public Vector min() {
        return min.clone();
    }

    @Override
    public Vector max() {
        return max.clone();
    }

    public static boolean integral(Vector point) {
        return point.getX() == point.getBlockX()
                && point.getY() == point.getBlockY()
                && point.getZ() == point.getBlockZ();
    }

    public Vector size() {
        return max().subtract(min).add(new Vector(1, 1, 1));
    }

    /** Block indices for hot paths without allocating copies of the corners. */
    public int minBlockX() {
        return min.getBlockX();
    }

    public int minBlockY() {
        return min.getBlockY();
    }

    public int minBlockZ() {
        return min.getBlockZ();
    }

    public int maxBlockX() {
        return max.getBlockX();
    }

    public int maxBlockY() {
        return max.getBlockY();
    }

    public int maxBlockZ() {
        return max.getBlockZ();
    }

    public void addChunkOrigins(World world, double y, Collection<Location> locations) {
        for (int x = minBlockX() >> 4; x <= maxBlockX() >> 4; x++)
            for (int z = minBlockZ() >> 4; z <= maxBlockZ() >> 4; z++)
                locations.add(new Location(world, x << 4, y, z << 4));
    }

    public BoundingBox toBoundingBox() {
        return BoundingBox.of(min, max().add(new Vector(1, 1, 1)));
    }

    public boolean contains(Vector point) {
        return contains(point.getX(), point.getY(), point.getZ());
    }

    public boolean contains(double x, double y, double z) {
        return containsColumn(x, z) && y >= min.getY() && y < max.getY() + 1;
    }

    public boolean overlaps(BoundingBox box) {
        return box.getMaxX() > min.getX()
                && box.getMinX() < max.getX() + 1
                && box.getMaxY() > min.getY()
                && box.getMinY() < max.getY() + 1
                && box.getMaxZ() > min.getZ()
                && box.getMinZ() < max.getZ() + 1;
    }

    public boolean containsColumn(double x, double z) {
        return x >= min.getX() && x < max.getX() + 1 && z >= min.getZ() && z < max.getZ() + 1;
    }

    public boolean contains(BlockBox other) {
        return other.min.isInAABB(min, max) && other.max.isInAABB(min, max);
    }

    public boolean overlaps(BlockBox other) {
        return min.getX() < other.max.getX() + 1
                && other.min.getX() < max.getX() + 1
                && min.getY() < other.max.getY() + 1
                && other.min.getY() < max.getY() + 1
                && min.getZ() < other.max.getZ() + 1
                && other.min.getZ() < max.getZ() + 1;
    }

    public BlockBox translated(Vector offset) {
        return new BlockBox(min().add(offset), max().add(offset));
    }
}
