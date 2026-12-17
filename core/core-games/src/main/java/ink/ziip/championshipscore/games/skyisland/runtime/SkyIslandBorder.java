package ink.ziip.championshipscore.games.skyisland.runtime;

import ink.ziip.championshipscore.games.skyisland.mechanics.SkyIslandBoundaryRules;

import org.bukkit.*;
import org.bukkit.entity.Player;

import java.util.*;

final class SkyIslandBorder {
    private static final Particle.DustOptions DUST = new Particle.DustOptions(Color.RED, 1);

    static void show(
            Player player,
            Location center,
            Location location,
            double distance,
            SkyIslandBoundaryRules.Bounds bounds) {
        if (Math.abs(distance - bounds.radius()) < 10)
            setParticles(player, center, location, bounds.radius(), bounds.radius() > 20);
        if (location.getY() > bounds.top() - 10) setHeightParticles(player, location, bounds.top());
        if (location.getY() < bounds.bottom() + 10 && bounds.bottom() != bounds.top())
            setHeightParticles(player, location, bounds.bottom());
    }

    private static void setParticles(
            Player player,
            Location center,
            Location location,
            double radiusSnapshot,
            boolean byAngle) {
        // This method is called by the synchronous border task. Bukkit/Paper entity and
        // world particle APIs must remain on the server thread; doing this asynchronously
        // can race player death/respawn and world/chunk teardown.
        World world = location.getWorld();

        double x = center.getX();
        double z = center.getZ();
        double x1 = location.getX();
        double z1 = location.getZ();
        double y = location.getY();

        if (world != null) {
            double alpha = Math.atan2(z1 - z, x1 - x);

            double start = byAngle ? alpha - 0.0872 : 0, end = byAngle ? alpha + 0.0872 : 20;
            for (double beta = start; beta <= end; beta += byAngle ? 0.01 : 1) {
                double x2 = x + radiusSnapshot * Math.cos(beta),
                        z2 = z + radiusSnapshot * Math.sin(beta);
                for (double h = y - 3; h < y + 5; h++)
                    player.spawnParticle(Particle.DUST, x2, h, z2, 1, DUST);
            }
        }
    }

    private static void setHeightParticles(Player player, Location location, double y) {
        // Called by the synchronous border task; keep the Bukkit calls on that thread.
        World world = location.getWorld();
        if (world != null) {
            for (int radius = 1; radius < 5; radius++) {
                for (double beta = 0; beta <= 20; beta += 1) {
                    double x2 = location.getX() + radius * Math.cos(beta);
                    double z2 = location.getZ() + radius * Math.sin(beta);
                    player.spawnParticle(Particle.DUST, x2, y, z2, 1, DUST);
                }
            }
        }
    }
}
