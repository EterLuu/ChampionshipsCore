package ink.ziip.championshipscore.games.acerace.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
public class AceRaceConfig extends BaseGameConfig {
    private final String resourceName = "acerace/map.yml";
    private final String folderName = "games/acerace/";

    @ConfigOption(path = "laps", nullable = true)
    private Integer laps;

    public int getLaps() {
        return laps == null ? games().aceRace().rules().defaultLaps() : laps;
    }

    /** Physical boundary of this course inside Ace Race's shared world. */
    @ConfigOption(path = "bounds.min", nullable = true)
    private Vector areaPos1;

    @ConfigOption(path = "bounds.max", nullable = true)
    private Vector areaPos2;

    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "start-spawn-point", nullable = true)
    private ConfiguredLocation startSpawnPoint;

    Vector startVector() {
        return startSpawnPoint == null ? null : startSpawnPoint.toVector();
    }

    public Location getStartSpawnPoint() {
        return resolveLocation(startSpawnPoint);
    }

    public void setStartSpawnPoint(Location value) {
        this.startSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "start-line.fall-y")
    private int startFallY;

    @ConfigOption(path = "start-line.pos1", nullable = true)
    private Vector startLinePos1;

    @ConfigOption(path = "start-line.pos2", nullable = true)
    private Vector startLinePos2;

    @ConfigOption(path = "finish-line.pos1", nullable = true)
    private Vector finishLinePos1;

    @ConfigOption(path = "finish-line.pos2", nullable = true)
    private Vector finishLinePos2;

    @ConfigOption(path = "progress-points")
    private ConfigurationSection progressPoints;

    @ConfigOption(path = "respawn-points")
    private List<ConfiguredLocation> respawnPoints;

    /**
     * Zero-based progress point reached after each respawn marker; -1 means the start segment, and
     * -2 means that the runtime should infer the segment from the marker's coordinates.
     */
    @ConfigOption(path = "respawn-progress-points", nullable = true)
    private List<Integer> respawnProgressPoints;

    public AceRaceConfig(@NotNull RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.AceRace;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    /** Supplies a mutable root for the guided progress-point editor. */
    public ConfigurationSection ensureProgressPoints() {
        if (progressPoints == null) progressPoints = configuration.createSection("progress-points");
        return progressPoints;
    }

    public List<ConfiguredLocation> ensureRespawnPoints() {
        if (respawnPoints == null) respawnPoints = new ArrayList<>();
        return respawnPoints;
    }

    public void setRespawnPoints(List<ConfiguredLocation> respawnPoints) {
        this.respawnPoints =
                respawnPoints == null ? new ArrayList<>() : new ArrayList<>(respawnPoints);
        ensureRespawnProgressPoints();
    }

    public List<Integer> ensureRespawnProgressPoints() {
        if (respawnProgressPoints == null) respawnProgressPoints = new ArrayList<>();
        while (respawnProgressPoints.size() < ensureRespawnPoints().size())
            respawnProgressPoints.add(-2);
        while (respawnProgressPoints.size() > ensureRespawnPoints().size())
            respawnProgressPoints.removeLast();
        return respawnProgressPoints;
    }

    public Integer getRespawnProgressPointBinding(int index, int progressPointCount) {
        if (respawnProgressPoints == null || index < 0 || index >= respawnProgressPoints.size())
            return null;
        Integer binding = respawnProgressPoints.get(index);
        if (binding == null || binding < -1 || binding >= progressPointCount) return null;
        return binding;
    }

    public void setRespawnProgressPointBinding(int index, int binding) {
        if (index < 0 || index >= ensureRespawnPoints().size()) return;
        if (binding < -1) binding = -2;
        ensureRespawnProgressPoints().set(index, binding);
    }

    public void addRespawnPoint(ConfiguredLocation location) {
        ensureRespawnPoints().add(location);
        ensureRespawnProgressPoints();
    }

    public void clearRespawnPoints() {
        ensureRespawnPoints().clear();
        ensureRespawnProgressPoints().clear();
    }

    public void moveRespawnPoint(int index, int newOrder) {
        if (index < 0
                || index >= ensureRespawnPoints().size()
                || newOrder < 1
                || newOrder > ensureRespawnPoints().size()) return;
        List<ConfiguredLocation> locations = ensureRespawnPoints();
        List<Integer> bindings = ensureRespawnProgressPoints();
        ConfiguredLocation location = locations.remove(index);
        Integer binding = bindings.remove(index);
        locations.add(newOrder - 1, location);
        bindings.add(newOrder - 1, binding);
    }

    public void removeRespawnPoint(int index) {
        if (index < 0 || index >= ensureRespawnPoints().size()) return;
        List<Integer> bindings = ensureRespawnProgressPoints();
        ensureRespawnPoints().remove(index);
        bindings.remove(index);
    }

    public boolean hasStartLine() {
        return startLinePos1 != null && startLinePos2 != null;
    }

    public boolean hasFinishLine() {
        return finishLinePos1 != null && finishLinePos2 != null;
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return this.getStartSpawnPoint();
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        return FormalCapacity.players(
                startSpawnPoint == null ? 0 : FormalCapacity.ANY, "start-spawn-point");
    }
}
