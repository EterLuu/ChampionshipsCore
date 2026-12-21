package ink.ziip.championshipscore.platform.bukkit.world.generation;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** Short-lived Paper audience for all samples of one effect, including nearby spectators. */
public final class NearbyParticles {
    private final World world;
    private final List<Player> viewers = new ArrayList<>();
    private final double x, y, z;

    public NearbyParticles(Location center) {
        this(center.getWorld(), center.getX(), center.getY(), center.getZ());
    }

    public NearbyParticles(World world, double x, double y, double z) {
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        for (Player player : world.getPlayers()) {
            double dx = player.getX() - x, dy = player.getY() - y, dz = player.getZ() - z;
            if (dx * dx + dy * dy + dz * dz <= 48 * 48) viewers.add(player);
        }
    }

    public boolean empty() {
        return viewers.isEmpty();
    }

    public void emit(
            Particle particle,
            double height,
            int count,
            double dx,
            double dy,
            double dz,
            double speed) {
        emit(particle, height, count, dx, dy, dz, speed, null);
    }

    public <T> void emit(
            Particle particle,
            double height,
            int count,
            double dx,
            double dy,
            double dz,
            double speed,
            T data) {
        if (!empty())
            world.spawnParticle(
                    particle,
                    viewers,
                    null,
                    x,
                    y + height,
                    z,
                    count,
                    dx,
                    dy,
                    dz,
                    speed,
                    data,
                    false);
    }

    public void dust(double offsetX, double height, double offsetZ, Particle.DustOptions dust) {
        if (!empty())
            world.spawnParticle(
                    Particle.DUST,
                    viewers,
                    null,
                    x + offsetX,
                    y + height,
                    z + offsetZ,
                    1,
                    0,
                    0,
                    0,
                    0,
                    dust,
                    false);
    }
}
