package ink.ziip.championshipscore.api.game.acerace.model;

import org.bukkit.Location;
import org.jetbrains.annotations.NotNull;

/**
 * A proximity marker which is bound to its surrounding progress segment from its position at load
 * time.
 */
public record AceRaceRespawnPoint(@NotNull Location location) {
    private static final double CAPTURE_RADIUS = 4.0D;
    private static final double CAPTURE_RADIUS_SQUARED = CAPTURE_RADIUS * CAPTURE_RADIUS;

    public AceRaceRespawnPoint {
        location = location.clone();
    }

    @Override
    public @NotNull Location location() {
        return location.clone();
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
        if (outside(location.getX(), from.getX(), segmentX)
                || outside(location.getZ(), from.getZ(), segmentZ)
                || outside(location.getY(), from.getY(), segmentY)) return -1.0D;
        var world = from.getWorld();
        if (world != to.getWorld()) return -1.0D;
        var markerWorld = location.getWorld();
        if (markerWorld != null && world != markerWorld) return -1.0D;

        double lengthSquared = segmentX * segmentX + segmentY * segmentY + segmentZ * segmentZ;
        double progress = 0.0D;
        if (lengthSquared > 0.0D) {
            progress =
                    ((location.getX() - from.getX()) * segmentX
                                    + (location.getY() - from.getY()) * segmentY
                                    + (location.getZ() - from.getZ()) * segmentZ)
                            / lengthSquared;
            progress = Math.max(0.0D, Math.min(1.0D, progress));
        }

        double nearestX = from.getX() + segmentX * progress;
        double nearestY = from.getY() + segmentY * progress;
        double nearestZ = from.getZ() + segmentZ * progress;
        double distanceX = location.getX() - nearestX;
        double distanceY = location.getY() - nearestY;
        double distanceZ = location.getZ() - nearestZ;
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
        return location.clone();
    }
}
