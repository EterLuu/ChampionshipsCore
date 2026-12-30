package ink.ziip.championshipscore.games.frosthunter.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.games.frosthunter.mechanics.BorderTimeline;
import ink.ziip.championshipscore.games.frosthunter.mechanics.BorderTimeline.Stage;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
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
    @ConfigOption(path = "bounds.min", nullable = true)
    private Vector areaPos1;

    @Setter
    @ConfigOption(path = "bounds.max", nullable = true)
    private Vector areaPos2;

    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    @ConfigOption(path = "border.center", nullable = true)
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
    private List<BlockBox> outer = List.of();
    private List<BlockBox> center = List.of();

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

    public List<BlockBox> templateGates(GateList list) {
        return list == GateList.OUTER ? outer : center;
    }

    public void setGates(GateList list, List<BlockBox> gates) {
        if (list == GateList.OUTER) outer = List.copyOf(gates);
        else center = List.copyOf(gates);
    }

    public List<BlockBox> gates(GateList list) {
        return templateGates(list).stream().map(this::resolveRuntimeBox).toList();
    }

    @Override
    protected void readSettings(MapSettings settings) {
        if (timerOverride() != null && timerOverride() <= 0) settings.reject("timer");
        if (initialSize < 1) settings.reject("border.initial-size");
        if (centerOpenRemaining < 0) settings.reject("gates.center-open-remaining");
        if (upperFloorActiveSize < 1) settings.reject("upper-floor.active-size");
        if (upperFloorEnabled && upperFloorMinY == null) settings.reject("upper-floor.min-y");
        borderStages = stages(settings);
        var bounds = settings.box("bounds");
        if (spectatorSpawnPoint == null) settings.reject("spawns.spectator");
        if (borderCenter == null) settings.reject("border.center");
        int count = FormalCapacity.distinct(teamSpawnPoints);
        if (count < 2 || count > 16 || count != teamSpawnPoints.size())
            settings.reject("team-spawn-points");
        if (bounds != null && borderCenter != null)
            for (int i = 0; i < teamSpawnPoints.size(); i++)
                if (!inside(teamSpawnPoints.get(i).toVector()))
                    settings.reject("team-spawn-points[" + i + "]");

        outer = gates(settings, "gates.outer", bounds);
        center = gates(settings, "gates.center", bounds);
        double volume = 0;
        for (var group : GateList.values())
            for (var gate : templateGates(group)) {
                var size = gate.size();
                volume += size.getX() * size.getY() * size.getZ();
            }
        if (volume > MAX_GATE_BLOCKS) settings.reject("gates");
    }

    private List<Stage> stages(MapSettings settings) {
        var stages = new ArrayList<Stage>();
        double previous = initialSize;
        for (var row : settings.rows("border.stages")) {
            var size = row.number("size");
            var teams = row.integer("trigger-teams", 0, 16);
            var remaining = row.integer("trigger-remaining", 0, Integer.MAX_VALUE);
            var delay = row.integer("delay-seconds", 0, Integer.MAX_VALUE);
            var duration = row.integer("duration-seconds", 1, Integer.MAX_VALUE);
            var earliest = row.integer("not-before-remaining", 0, Integer.MAX_VALUE);
            if (size != null && (size < 1 || size >= previous)) row.reject("size");
            if (teams != null && remaining != null && teams == 0 && remaining == 0) {
                row.reject("trigger-teams");
                row.reject("trigger-remaining");
            }
            if (size != null) previous = size;
            if (size != null
                    && teams != null
                    && remaining != null
                    && delay != null
                    && duration != null
                    && earliest != null)
                stages.add(new Stage(size, teams, remaining, delay, duration, earliest));
        }
        return List.copyOf(stages);
    }

    private static List<BlockBox> gates(MapSettings settings, String key, BlockBox bounds) {
        var gates = new ArrayList<BlockBox>();
        for (var row : settings.rows(key)) {
            var gate = row.box();
            if (gate == null) continue;
            if (!BlockBox.integral(gate.min())) row.reject("min");
            if (!BlockBox.integral(gate.max())) row.reject("max");
            if (bounds != null && !bounds.contains(gate)) row.reject();
            gates.add(gate);
        }
        return List.copyOf(gates);
    }

    @Override
    protected void saveCustomOptions() {
        configuration.set("gates.outer", outer.stream().map(FrostHunterConfig::writeGate).toList());
        configuration.set(
                "gates.center", center.stream().map(FrostHunterConfig::writeGate).toList());
    }

    private static Map<String, Object> writeGate(BlockBox gate) {
        Map<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("min", VectorConfig.toMap(gate.min()));
        row.put("max", VectorConfig.toMap(gate.max()));
        return row;
    }

    public boolean onUpperFloor(double y, double size) {
        return upperFloorEnabled && size <= upperFloorActiveSize && y >= upperFloorMinY;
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
