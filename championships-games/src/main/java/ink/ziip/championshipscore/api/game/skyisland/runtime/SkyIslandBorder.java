package ink.ziip.championshipscore.api.game.skyisland.runtime;

import ink.ziip.championshipscore.api.game.skyisland.mechanics.SkyIslandBoundaryRules;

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

            for (double h = y - 3; h < y + 5; h++) {
                double beta, endBeta, increment;
                if (byAngle) {
                    beta = alpha - 0.0872;
                    endBeta = alpha + 0.0872;
                    increment = 0.01;
                } else {
                    beta = 0;
                    endBeta = 20;
                    increment = 1;
                }
                for (; beta <= endBeta; beta += increment) {
                    double x2 = center.getX() + radiusSnapshot * Math.cos(beta);
                    double z2 = center.getZ() + radiusSnapshot * Math.sin(beta);
                    Location particleLoc = new Location(center.getWorld(), x2, h, z2);
                    player.spawnParticle(Particle.DUST, particleLoc, 1, DUST);
                }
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
                    Location particleLoc = new Location(location.getWorld(), x2, y, z2);
                    player.spawnParticle(Particle.DUST, particleLoc, 1, DUST);
                }
            }
        }
    }
}
