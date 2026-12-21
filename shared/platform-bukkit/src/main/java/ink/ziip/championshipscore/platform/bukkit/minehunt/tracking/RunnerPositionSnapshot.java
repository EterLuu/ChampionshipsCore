package ink.ziip.championshipscore.platform.bukkit.minehunt.tracking;

import org.bukkit.Location;

/** A position crossing region boundaries never retains a Player, Location or World. */
public record RunnerPositionSnapshot(String world, double x, double y, double z, String name) {
    public static RunnerPositionSnapshot of(Location at, String name) {
        return new RunnerPositionSnapshot(
                at.getWorld().getName(), at.getX(), at.getY(), at.getZ(), name);
    }
}
