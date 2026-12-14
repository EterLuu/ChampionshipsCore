package ink.ziip.championshipscore.games.acerace.model;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;

import org.bukkit.Location;
import org.jetbrains.annotations.NotNull;

/**
 * A proximity marker which is bound to its surrounding progress segment from its position at load
 * time.
 */
public record AceRaceRespawnPoint(@NotNull ConfiguredLocation coordinates) {
    private static final double CAPTURE_RADIUS = 4.0D;
    private static final double CAPTURE_RADIUS_SQUARED = CAPTURE_RADIUS * CAPTURE_RADIUS;

    public AceRaceRespawnPoint(Location location) {
        this(
                ink.ziip.championshipscore.core.config.location.LocationConfig.capture(
                        location, null));
    }

    public Location location() {
        return destination();
    }

    public Location destination(org.bukkit.World world) {
        return new Location(
                world,
                coordinates.x(),
                coordinates.y(),
                coordinates.z(),
                coordinates.yaw(),
                coordinates.pitch());
    }

    boolean reached(@NotNull Location from, @NotNull Location to) {
        return crossingProgress(from, to) >= 0.0D;
    }

    /** Returns where this marker is reached along the movement segment, or -1 when not reached. */
    public double crossingProgress(@NotNull Location from, @NotNull Location to) {
        // Reject distant markers before resolving worlds and projecting onto the segment.
        double segmentX = to.getX() - from.getX();
        double segmentY = to.getY() - from.getY();
        double segmentZ = to.getZ() - from.getZ();
        if (outside(coordinates.x(), from.getX(), segmentX)
                || outside(coordinates.z(), from.getZ(), segmentZ)
                || outside(coordinates.y(), from.getY(), segmentY)) return -1.0D;
        var world = from.getWorld();
        if (world != to.getWorld()) return -1.0D;
        if (coordinates.world() != null
                && (world == null || !coordinates.world().equals(world.getName()))) return -1D;

        double lengthSquared = segmentX * segmentX + segmentY * segmentY + segmentZ * segmentZ;
        double progress = 0.0D;
        if (lengthSquared > 0.0D) {
            progress =
                    ((coordinates.x() - from.getX()) * segmentX
                                    + (coordinates.y() - from.getY()) * segmentY
                                    + (coordinates.z() - from.getZ()) * segmentZ)
                            / lengthSquared;
            progress = Math.max(0.0D, Math.min(1.0D, progress));
        }

        double nearestX = from.getX() + segmentX * progress;
        double nearestY = from.getY() + segmentY * progress;
        double nearestZ = from.getZ() + segmentZ * progress;
        double distanceX = coordinates.x() - nearestX;
        double distanceY = coordinates.y() - nearestY;
        double distanceZ = coordinates.z() - nearestZ;
        return distanceX * distanceX + distanceY * distanceY + distanceZ * distanceZ
                        <= CAPTURE_RADIUS_SQUARED
                ? progress
                : -1.0D;
    }

    private static boolean outside(double point, double start, double delta) {
        double distance = point - start;
        if (distance > CAPTURE_RADIUS) return point - (start + delta) > CAPTURE_RADIUS;
        if (distance < -CAPTURE_RADIUS) return point - (start + delta) < -CAPTURE_RADIUS;
        return false;
    }

    public @NotNull Location destination() {
        return destination(null);
    }
}
