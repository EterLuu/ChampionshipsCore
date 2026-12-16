package ink.ziip.championshipscore.games.skyisland.geometry;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;

import lombok.Getter;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Map-owned sky island positions and containment boundary, deliberately excluding rules and
 * scoring.
 */
@Getter
public final class SkyIslandMapGeometry {
    private final Vector boundaryMin;
    private final Vector boundaryMax;
    private final Location boundaryCenter;
    private final Location spectatorSpawn;
    private final List<ConfiguredLocation> teamSpawns;

    private SkyIslandMapGeometry(
            Vector boundaryMin,
            Vector boundaryMax,
            Location boundaryCenter,
            Location spectatorSpawn,
            List<ConfiguredLocation> teamSpawns) {
        this.boundaryMin = boundaryMin;
        this.boundaryMax = boundaryMax;
        this.boundaryCenter = boundaryCenter;
        this.spectatorSpawn = spectatorSpawn;
        this.teamSpawns = teamSpawns == null ? List.of() : List.copyOf(teamSpawns);
    }

    public static @NotNull SkyIslandMapGeometry from(@NotNull SkyIslandConfig config) {
        return new SkyIslandMapGeometry(
                Vector.getMinimum(config.getAreaPos1(), config.getAreaPos2()),
                Vector.getMaximum(config.getAreaPos1(), config.getAreaPos2()),
                config.getBoundaryCenterPoint(),
                config.getSpectatorSpawnPoint(),
                config.getTeamSpawnPoints());
    }
}
