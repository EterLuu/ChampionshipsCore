package ink.ziip.championshipscore.games.frostbiteconquest.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.games.frostbiteconquest.geometry.SamplePort;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

@Getter
public final class ConquestConfig extends BaseGameConfig {
    public static final int SPAWN_COUNT = 16;
    public static final int OBJECTIVE_COUNT = 14;
    public static final int LEGACY_OBJECTIVE_COUNT = 13;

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

    @Setter
    @ConfigOption(path = "item-points", nullable = true)
    private List<ConfiguredLocation> tacticalSupplyPoints;

    @Setter
    @ConfigOption(path = "bounds.min", nullable = true)
    private Vector areaPos1;

    @Setter
    @ConfigOption(path = "bounds.max", nullable = true)
    private Vector areaPos2;

    public ConquestConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public boolean isPrepareReady() {
        if (!super.isPrepareReady() || spectatorSpawnPoint == null) return false;
        try {
            points(spawnPoints, SPAWN_COUNT);
            int objCount = objectives == null ? 0 : objectives.size();
            if (objCount != OBJECTIVE_COUNT && objCount != LEGACY_OBJECTIVE_COUNT) return false;
            points(objectives, objCount);
            if (supplyPoints == null || supplyPoints.isEmpty()) return false;
            points(supplyPoints, supplyPoints.size());
            if (tacticalSupplyPoints != null && !tacticalSupplyPoints.isEmpty())
                points(tacticalSupplyPoints, tacticalSupplyPoints.size());
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public List<Location> objectiveLocations() {
        int objCount = objectives == null ? 0 : objectives.size();
        if (objCount != OBJECTIVE_COUNT && objCount != LEGACY_OBJECTIVE_COUNT)
            throw new IllegalArgumentException(
                    "Expected 14 (or legacy 13) objectives in " + areaName);
        List<Location> resolved = locations(objectives, objCount);
        if (resolved.size() == LEGACY_OBJECTIVE_COUNT) {
            var padded = new java.util.ArrayList<>(resolved);
            padded.add(resolved.getLast().clone());
            return List.copyOf(padded);
        }
        return resolved;
    }

    public boolean dualHarborLayout() {
        return objectives != null && objectives.size() == OBJECTIVE_COUNT;
    }

    public List<Location> supplyLocations() {
        if (supplyPoints == null || supplyPoints.isEmpty())
            throw new IllegalArgumentException("Missing supply points");
        return locations(supplyPoints, supplyPoints.size());
    }

    public List<Location> tacticalLocations() {
        if (tacticalSupplyPoints == null || tacticalSupplyPoints.isEmpty()) return List.of();
        return locations(tacticalSupplyPoints, tacticalSupplyPoints.size());
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.FrostbiteConquest;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    public List<Location> locations(List<ConfiguredLocation> values, int expected) {
        return points(values, expected).stream().map(this::resolveLocation).toList();
    }

    private List<ConfiguredLocation> points(List<ConfiguredLocation> values, int expected) {
        if (values == null
                || values.size() != expected
                || values.stream().anyMatch(Objects::isNull)
                || new HashSet<>(values).size() != expected)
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

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int teams = Math.min(SPAWN_COUNT, FormalCapacity.distinct(spawnPoints));
        return new FormalCapacity(teams, 4, teams * 4, "spawn-points");
    }

    public Vector runtimeOffset() {
        return resolveRuntimeVector(new Vector());
    }

    public boolean flagshipHarbor() {
        if (!dualHarborLayout()
                || areaPos1 == null
                || areaPos2 == null
                || !Vector.getMinimum(areaPos1, areaPos2)
                        .equals(
                                new Vector(
                                        SamplePort.MIN_X,
                                        SamplePort.BASE_Y,
                                        SamplePort.MIN_Z))
                || !Vector.getMaximum(areaPos1, areaPos2)
                        .equals(
                                new Vector(
                                        SamplePort.MAX_X, 128, SamplePort.MAX_Z)))
            return false;
        for (int i = 0; i < OBJECTIVE_COUNT; i++) {
            var p = objectives.get(i);
            var layout = SamplePort.OBJECTIVES.get(i);
            if (p == null
                    || p.x() != layout.x() + .5
                    || p.z() != layout.z() + .5
                    || p.y() != SamplePort.HARBOR_FLOOR_Y + 1) return false;
        }
        return true;
    }
}
