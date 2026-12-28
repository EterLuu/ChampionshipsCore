package ink.ziip.championshipscore.games.laser.presentation;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.Collection;
import java.util.List;

/** Native laser trail rendered only to the current game's chosen viewers in the shot's world. */
public final class LaserBeam {
    private static final float SIZE = 0.35F;
    private static final Color NEUTRAL = Color.fromRGB(0xE8FFFF);

    private LaserBeam() {}

    /** Capture the nearby audience once per shot, including viewers near its far endpoint. */
    public static List<Player> viewers(
            World world,
            Location eye,
            Vector direction,
            double range,
            Collection<Player> candidates) {
        double length = direction.length();
        double fx = direction.getX() / length,
                fy = direction.getY() / length,
                fz = direction.getZ() / length;
        var nearby = new java.util.ArrayList<Player>();
        for (Player player : candidates) {
            if (!player.getWorld().equals(world)) continue;
            double dx = player.getX() - eye.getX(),
                    dy = player.getY() - eye.getY(),
                    dz = player.getZ() - eye.getZ();
            double along = Math.clamp(dx * fx + dy * fy + dz * fz, 0D, range);
            dx -= fx * along;
            dy -= fy * along;
            dz -= fz * along;
            if (dx * dx + dy * dy + dz * dz <= 64 * 64) nearby.add(player);
        }
        return nearby;
    }

    public static void draw(
            World world, Location eye, Vector direction, double distance, List<Player> viewers) {
        draw(world, eye, direction, distance, viewers, NEUTRAL);
    }

    /** Colours the trail so both sides can tell whose shot it is. */
    public static void draw(
            World world,
            Location eye,
            Vector direction,
            double distance,
            List<Player> viewers,
            Color color) {
        if (viewers.isEmpty()) return;
        var dust = new Particle.DustOptions(color, SIZE);
        for (double d = 0; d <= distance; d = Math.min(distance, d + (d < 24 ? 1.25D : 2.25D))) {
            world.spawnParticle(
                    Particle.DUST,
                    viewers,
                    null,
                    eye.getX() + direction.getX() * d,
                    eye.getY() + direction.getY() * d,
                    eye.getZ() + direction.getZ() * d,
                    1,
                    0,
                    0,
                    0,
                    0,
                    dust,
                    false);
            if (d == distance) break;
        }
    }
}
