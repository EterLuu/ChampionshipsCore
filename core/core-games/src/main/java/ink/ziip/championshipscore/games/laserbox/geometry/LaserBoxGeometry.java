package ink.ziip.championshipscore.games.laserbox.geometry;

import ink.ziip.championshipscore.core.game.spatial.SpatialTemplate;
import ink.ziip.championshipscore.core.game.spatial.SpatialTransform;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** All spatial values belonging to one generated LaserBox copy. */
public record LaserBoxGeometry(
        Location rightSpawn, Location leftSpawn, Location spectatorSpawn, List<Vector> supplyPoints)
        implements SpatialTemplate<LaserBoxGeometry> {
    public static LaserBoxGeometry from(LaserBoxConfig config) {
        return new LaserBoxGeometry(
                config.getRightSpawnPoint(),
                config.getLeftSpawnPoint(),
                config.getSpectatorSpawnPoint(),
                config.supplies().stream().map(Location::toVector).toList());
    }

    @Override
    public @NotNull LaserBoxGeometry transform(@NotNull SpatialTransform transform) {
        return new LaserBoxGeometry(
                transform.apply(rightSpawn),
                transform.apply(leftSpawn),
                transform.apply(spectatorSpawn),
                supplyPoints.stream().map(transform::apply).toList());
    }
}
