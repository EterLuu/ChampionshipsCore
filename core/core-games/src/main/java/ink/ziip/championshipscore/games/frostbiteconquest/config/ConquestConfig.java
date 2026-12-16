package ink.ziip.championshipscore.games.frostbiteconquest.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.List;

@Getter
public final class ConquestConfig extends BaseGameConfig {
    private final String resourceName = "frostbite-conquest/map.yml";
    private final String folderName = "games/frostbite-conquest/";

    @Setter
    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @Setter
    @ConfigOption(path = "spawn-points")
    private List<ConfiguredLocation> spawnPoints;

    @Setter
    @ConfigOption(path = "objectives")
    private List<ConfiguredLocation> objectives;

    @Setter
    @ConfigOption(path = "supply-points")
    private List<ConfiguredLocation> supplyPoints;

    @ConfigOption(path = "bounds.min", nullable = true)
    private Vector areaPos1;

    @ConfigOption(path = "bounds.max", nullable = true)
    private Vector areaPos2;

    public ConquestConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public boolean isPrepareReady() {
        if (!super.isPrepareReady() || spectatorSpawnPoint == null) return false;
        try {
            points(spawnPoints, 16);
            points(objectives, 13);
            if (supplyPoints == null || supplyPoints.isEmpty()) return false;
            points(supplyPoints, supplyPoints.size());
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public List<Location> supplyLocations() {
        if (supplyPoints == null || supplyPoints.isEmpty())
            throw new IllegalArgumentException("Missing supply points");
        return locations(supplyPoints, supplyPoints.size());
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.FrostbiteConquest;
    }

    @Override
    public int getLatestVersion() {
        return 1;
    }

    public List<Location> locations(List<ConfiguredLocation> values, int expected) {
        return points(values, expected).stream().map(this::resolveLocation).toList();
    }

    private List<ConfiguredLocation> points(List<ConfiguredLocation> values, int expected) {
        if (values == null
                || values.size() != expected
                || values.stream().anyMatch(java.util.Objects::isNull)
                || new java.util.HashSet<>(values).size() != expected)
            throw new IllegalArgumentException(
                    "Expected " + expected + " map anchors in " + areaName);
        return values.stream().map(s -> s.acceptWorld(runtimeWorldName())).toList();
    }

    public Vector getAreaPos1() {
        return resolveRuntimeVector(areaPos1);
    }

    public Vector getAreaPos2() {
        return resolveRuntimeVector(areaPos2);
    }
}
