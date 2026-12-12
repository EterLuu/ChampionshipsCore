package ink.ziip.championshipscore.api.game.frostbiteconquest.config;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.config.BaseGameConfig;
import ink.ziip.championshipscore.configuration.ConfigOption;
import ink.ziip.championshipscore.configuration.location.ConfiguredLocation;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.List;

@Getter
public final class ConquestConfig extends BaseGameConfig {
    private final String resourceName = "frostbite-conquest/area.yml";
    private final String folderName = "frostbite-conquest/";

    @Setter
    @ConfigOption(path = "name")
    private String areaName;

    @Setter
    @ConfigOption(path = "spectator-spawn", nullable = true)
    private Location spectatorSpawnPoint;

    @Setter
    @ConfigOption(path = "spawn-points")
    private List<String> spawnPoints;

    @Setter
    @ConfigOption(path = "objectives")
    private List<String> objectives;

    @Setter
    @ConfigOption(path = "supply-points")
    private List<String> supplyPoints;

    @ConfigOption(path = "arena-min", nullable = true)
    private Vector areaPos1;

    @ConfigOption(path = "arena-max", nullable = true)
    private Vector areaPos2;

    public ConquestConfig(ChampionshipsCore plugin, String name) {
        super(plugin, name);
    }

    @Override
    public boolean isPrepareReady() {
        if (!super.isPrepareReady() || spectatorSpawnPoint == null) return false;
        try {
            locations(spawnPoints, 16);
            locations(objectives, 13);
            supplyLocations();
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
    public int getLatestVersion() {
        return 1;
    }

    public List<Location> locations(List<String> values, int expected) {
        if (values == null
                || values.size() != expected
                || values.stream().anyMatch(java.util.Objects::isNull)
                || new java.util.HashSet<>(values).size() != expected)
            throw new IllegalArgumentException(
                    "Expected " + expected + " map anchors in " + areaName);
        return values.stream()
                .map(
                        s ->
                                ConfiguredLocation.read(s)
                                        .requireWorld(getConfiguredWorld())
                                        .resolve(Bukkit::getWorld))
                .toList();
    }
}
