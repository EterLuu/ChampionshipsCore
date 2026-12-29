package ink.ziip.championshipscore.games.frosthunter.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.games.frosthunter.mechanics.BorderTimeline;
import ink.ziip.championshipscore.games.frosthunter.mechanics.BorderTimeline.Stage;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class FrostHunterConfig extends BaseGameConfig {
    // Bound the total work for one close/restore pass, including overlapping selections.
    public static final int MAX_GATE_BLOCKS = 32768;

    public enum GateList {
        OUTER,
        CENTER
    }

    @Setter
    @ConfigOption(path = "bounds.min")
    private Vector areaPos1;

    @Setter
    @ConfigOption(path = "bounds.max")
    private Vector areaPos2;

    @ConfigOption(path = "spawns.spectator")
    private ConfiguredLocation spectatorSpawnPoint;

    @ConfigOption(path = "border.center")
    private ConfiguredLocation borderCenter;

    @ConfigOption(path = "team-spawn-points")
    private List<ConfiguredLocation> teamSpawnPoints = List.of();

    @Getter
    @ConfigOption(path = "border.initial-size")
    private double initialSize;

    @Getter
    @ConfigOption(path = "gates.center-open-remaining")
    private int centerOpenRemaining;

    @Getter
    @ConfigOption(path = "upper-floor.enabled")
    private boolean upperFloorEnabled;

    @Getter
    @ConfigOption(path = "upper-floor.min-y", nullable = true)
    private Double upperFloorMinY;

    @Getter
    @ConfigOption(path = "upper-floor.active-size")
    private double upperFloorActiveSize;

    @Getter private List<Stage> borderStages = List.of();
    private List<Gate> outer = List.of();
    private List<Gate> center = List.of();

    public FrostHunterConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public String getFolderName() {
        return "games/frosthunter/";
    }

    @Override
    public String getResourceName() {
        return "frosthunter/map.yml";
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.FrostHunter;
    }

    @Override
    public Vector getAreaPos1() {
        return resolveRuntimeVector(areaPos1);
    }

    @Override
    public Vector getAreaPos2() {
        return resolveRuntimeVector(areaPos2);
    }

    @Override
    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    @Override
    public void setSpectatorSpawnPoint(Location location) {
        spectatorSpawnPoint = captureLocation(location);
    }

    public Location getBorderCenter() {
        return resolveLocation(borderCenter);
    }

    public void setBorderCenter(Location location) {
        borderCenter = captureLocation(location);
    }

    public List<ConfiguredLocation> templateTeamSpawnPoints() {
        return teamSpawnPoints;
    }

    public void setTeamSpawnPoints(List<ConfiguredLocation> points) {
        teamSpawnPoints = List.copyOf(points);
    }

    public List<ConfiguredLocation> getTeamSpawnPoints() {
        return runtimePoints(teamSpawnPoints);
    }

    public List<Gate> templateGates(GateList list) {
        return list == GateList.OUTER ? outer : center;
    }

    public void setGates(GateList list, List<Gate> gates) {
        if (list == GateList.OUTER) outer = List.copyOf(gates);
        else center = List.copyOf(gates);
    }

    public List<Gate> gates(GateList list) {
        return templateGates(list).stream()
                .map(g -> new Gate(resolveRuntimeVector(g.min()), resolveRuntimeVector(g.max())))
                .toList();
    }

    @Override
    public void loadFromConfiguration(YamlConfiguration document) {
        super.loadFromConfiguration(document);
        borderStages =
                rows(document, "border.stages").stream().map(FrostHunterConfig::stage).toList();
        outer = rows(document, "gates.outer").stream().map(Gate::read).toList();
        center = rows(document, "gates.center").stream().map(Gate::read).toList();
        if (isPrepareReady()) validateMap();
        else validateSettings();
    }

    private static List<?> rows(YamlConfiguration document, String key) {
        if (document.get(key) instanceof List<?> rows) return rows;
        throw new IllegalArgumentException(key);
    }

    private static Stage stage(Object raw) {
        if (!(raw instanceof Map<?, ?> row) || !(row.get("size") instanceof Number size))
            throw new IllegalArgumentException("border.stages.size");
        return new Stage(
                size.doubleValue(),
                integer(row, "trigger-teams"),
                integer(row, "trigger-remaining"),
                integer(row, "delay-seconds"),
                integer(row, "duration-seconds"),
                integer(row, "not-before-remaining"));
    }

    private static int integer(Map<?, ?> row, String key) {
        if (row.get(key) instanceof Integer value) return value;
        throw new IllegalArgumentException("border.stages." + key);
    }

    @Override
    protected void saveCustomOptions() {
        configuration.set("gates.outer", outer.stream().map(Gate::write).toList());
        configuration.set("gates.center", center.stream().map(Gate::write).toList());
    }

    public boolean onUpperFloor(double y, double size) {
        return upperFloorEnabled && size <= upperFloorActiveSize && y >= upperFloorMinY;
    }

    private void validateSettings() {
        if (timerOverride() != null && timerOverride() <= 0)
            throw new IllegalArgumentException("timer");
        if (initialSize < 1) throw new IllegalArgumentException("border.initial-size");
        if (centerOpenRemaining < 0)
            throw new IllegalArgumentException("gates.center-open-remaining");
        if (upperFloorActiveSize < 1 || (upperFloorEnabled && upperFloorMinY == null))
            throw new IllegalArgumentException("upper-floor");
        double size = initialSize;
        for (Stage stage : borderStages) {
            if (stage.size() >= size) throw new IllegalArgumentException("border.stages.size");
            size = stage.size();
        }
    }

    /** Full validation is deferred for incomplete drafts, then repeated on published loads. */
    public void validateMap() {
        validateSettings();
        if (areaPos1 == null || areaPos2 == null || !areaPos1.isInAABB(areaPos1, areaPos2))
            throw new IllegalArgumentException("bounds");
        if (spectatorSpawnPoint == null) throw new IllegalArgumentException("spawns.spectator");
        if (borderCenter == null) throw new IllegalArgumentException("border.center");
        int count = FormalCapacity.distinct(teamSpawnPoints);
        if (count < 2 || count > 16 || count != teamSpawnPoints.size())
            throw new IllegalArgumentException("team-spawn-points");
        for (var p : teamSpawnPoints)
            if (!inside(p.toVector()))
                throw new IllegalArgumentException("team-spawn-points / bounds / border");
        double volume = 0;
        for (var group : GateList.values())
            for (var gate : templateGates(group)) {
                volume += gate.volume();
                if (!gate.min().isInAABB(areaPos1, areaPos2)
                        || !gate.max().isInAABB(areaPos1, areaPos2)
                        || volume > MAX_GATE_BLOCKS)
                    throw new IllegalArgumentException("gates / bounds / " + MAX_GATE_BLOCKS);
            }
    }

    private boolean inside(Vector local) {
        return new Vector(local.getBlockX(), local.getBlockY(), local.getBlockZ())
                        .isInAABB(areaPos1, areaPos2)
                && BorderTimeline.distance(
                                local.getX(),
                                local.getZ(),
                                borderCenter.x(),
                                borderCenter.z(),
                                initialSize)
                        > 0;
    }

    /** Probe four neighbouring cells in resident chunks, retaining the authored fallback. */
    public List<Location> seats(int teamIndex) {
        var point = teamSpawnPoints.get(teamIndex);
        var anchor = resolveLocation(point);
        var seats = new ArrayList<Location>(4);
        for (int i = 0; i < 4; i++) {
            int dx = i < 2 ? -1 : 1;
            int dz = i % 2 == 0 ? -1 : 1;
            var safe = TeleportPositions.ground(anchor.clone().add(dx, 0, dz));
            if (safe == null || !inside(new Vector(point.x() + dx, safe.getY(), point.z() + dz)))
                seats.add(anchor.clone());
            else seats.add(safe);
        }
        return List.copyOf(seats);
    }

    @Override
    protected Location configuredPlayerSpawn() {
        return GameSpawnResolver.firstPoint(this, teamSpawnPoints);
    }

    @Override
    public List<Location> roundPreloadLocations() {
        var points = new ArrayList<>(super.roundPreloadLocations());
        points.add(getBorderCenter());
        for (var p : teamSpawnPoints) points.add(resolveLocation(p));
        return points;
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int count = FormalCapacity.distinct(teamSpawnPoints);
        return new FormalCapacity(count, 4, count * 4, "team-spawn-points");
    }
}
