package ink.ziip.championshipscore.api.game.acerace.geometry;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

/** Red speed stations are detected by the distance to each block's centre. */
public final class AceRaceSpeedStations {
    private static final int LAND_RADIUS = 2;
    private static final int WATER_RADIUS = 4;
    private static final int MAX_SAMPLES = 128;

    private AceRaceSpeedStations() {}

    public static boolean crossed(Location from, Location to, boolean inWater) {
        World world = to.getWorld();
        if (world == null) return false;
        int radius = inWater ? WATER_RADIUS : LAND_RADIUS;
        if (near(world, to, null, radius)) return true;
        if (!world.equals(from.getWorld())) return false;

        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        double lengthSquared = dx * dx + dy * dy + dz * dz;
        if (lengthSquared <= 1D) return false;
        int samples = Math.min(MAX_SAMPLES, (int) Math.ceil(Math.sqrt(lengthSquared)));

        // Walk back from the endpoint so adjacent samples can share their overlap. Compute
        // positions from the original start to retain the exact boundary decisions.
        Location checked = to;
        for (int i = samples - 1; i > 0; i--) {
            double t = i / (double) samples;
            Location sample =
                    new Location(
                            world,
                            from.getX() + dx * t,
                            from.getY() + dy * t,
                            from.getZ() + dz * t);
            if (near(world, sample, checked, radius)) return true;
            checked = sample;
        }
        return false;
    }

    private static boolean near(World world, Location sample, Location checked, int radius) {
        int x = sample.getBlockX();
        int y = sample.getBlockY();
        int z = sample.getBlockZ();
        double limit = radius * radius;
        for (int bx = x - radius; bx <= x + radius; bx++) {
            double dx = sample.getX() - (bx + 0.5D);
            for (int by = y - radius; by <= y + radius; by++) {
                double dy = sample.getY() - (by + 0.5D);
                double xy = dx * dx + dy * dy;
                if (xy > limit) continue;
                for (int bz = z - radius; bz <= z + radius; bz++) {
                    double dz = sample.getZ() - (bz + 0.5D);
                    if (xy + dz * dz > limit) continue;
                    if (checked != null && inside(checked, bx, by, bz, limit)) continue;
                    if (world.getBlockAt(bx, by, bz).getType() == Material.RED_GLAZED_TERRACOTTA)
                        return true;
                }
            }
        }
        return false;
    }

    private static boolean inside(Location sample, int x, int y, int z, double limit) {
        double dx = sample.getX() - (x + 0.5D);
        double dy = sample.getY() - (y + 0.5D);
        double dz = sample.getZ() - (z + 0.5D);
        return dx * dx + dy * dy + dz * dz <= limit;
    }
}
