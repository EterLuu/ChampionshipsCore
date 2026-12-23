package ink.ziip.championshipscore.games.craftingfeast.geometry;

import org.bukkit.Location;

/**
 * Fixed customer waypoints: the spot behind a chair and the way out. {@link FeastFloor} plans the
 * walk between them; on their own they are the route the native pathfinder follows when the floor
 * offers no plan. All points are copy-local.
 */
public final class FeastRoutes {
    private FeastRoutes() {}

    public static Location approach(Location seat, double floorY) {
        return behind(seat, floorY, 1.6);
    }

    /** Right behind the chair when a guest can stand there, otherwise one block further back. */
    public static Location approach(Location seat, double floorY, FeastFloor floor) {
        Location close = behind(seat, floorY, 1);
        return floor.standable(close) ? close : approach(seat, floorY);
    }

    private static Location behind(Location seat, double floorY, double distance) {
        // Seat yaw faces the table; approach its back without asking the pathfinder to climb it.
        double yaw = Math.toRadians(seat.getYaw());
        Location point = seat.clone().add(Math.sin(yaw) * distance, 0, -Math.cos(yaw) * distance);
        // Native navigation finishes at a block centre, not an arbitrary fractional coordinate.
        point.setX(point.getBlockX() + 0.5);
        point.setZ(point.getBlockZ() + 0.5);
        point.setY(floorY);
        return point;
    }
}
