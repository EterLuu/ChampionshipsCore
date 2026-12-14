package ink.ziip.championshipscore.games.frostbite.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.config.FourArenaConfig;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.*;
import org.bukkit.util.Vector;

import java.util.*;

@Getter
@Setter
public final class FrostbiteConfig extends FourArenaConfig {
    private final String resourceName = "frostbite-showdown/area.yml";
    private final String folderName = "frostbite-showdown/";

    @ConfigOption(path = "world-name")
    private String worldName;

    @ConfigOption(path = "timer")
    private int timer = 210;

    @ConfigOption(path = "freeze-seconds")
    private int freezeSeconds = 5;

    @ConfigOption(path = "heat-seconds")
    private int heatSeconds = 3;

    @ConfigOption(path = "item-respawn-seconds")
    private int itemRespawnSeconds = 30;

    @ConfigOption(path = "points-per-kill")
    private int pointsPerKill = 6;

    @ConfigOption(path = "rank-points-per-player")
    private List<Integer> rankPointsPerPlayer = List.of(60, 55, 50, 45, 40, 35, 30, 25, 20, 15, 10);

    @ConfigOption(path = "copy-spacing")
    private int copySpacing = 256;

    @ConfigOption(path = "spawn-points")
    private List<String> spawnPoints = List.of();

    @ConfigOption(path = "item-points")
    private List<String> itemPoints = List.of();

    @ConfigOption(path = "spectator-spawn", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    public FrostbiteConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @Override
    public Vector getAreaPos1() {
        return resolveRuntimeVector(hasCopyLayout() ? getCopyGrid().origin(0) : getArenaMin());
    }

    @Override
    public Vector getAreaPos2() {
        if (hasCopyLayout())
            return resolveRuntimeVector(
                    getCopyGrid().origin(3).add(getCopySize()).subtract(new Vector(1, 1, 1)));
        return getArenaMax() == null
                ? null
                : resolveRuntimeVector(getArenaMax()).add(new Vector(copySpacing, 0, copySpacing));
    }

    public Vector offset(int arena) {
        if (hasCopyLayout()) return resolveRuntimeVector(getCopyGrid().delta(arena));
        return resolveRuntimeVector(
                new Vector((arena % 2) * copySpacing, 0, (arena / 2) * copySpacing));
    }

    public Location point(String text, int arena) {
        Location location = parsePoint(text, worldName);
        location.setWorld(Bukkit.getWorld(runtimeWorldName()));
        return location.add(offset(arena));
    }

    static Location parsePoint(String text, String worldName) {
        ConfiguredLocation point = ConfiguredLocation.read(text);
        if (point == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("frostbite-config.parse-point-1"));
        return point.requireWorld(worldName).resolve(identifier -> null);
    }

    public List<Location> spawns(int arena) {
        return spawnPoints.stream().map(p -> point(p, arena)).toList();
    }

    public boolean contains(Location location, int arena) {
        if (location.getWorld() == null
                || !location.getWorld().getName().equals(runtimeWorldName())) return false;
        Vector p = location.toVector().subtract(offset(arena));
        return p.isInAABB(getArenaMin(), getArenaMax());
    }

    public void validate() {
        Vector arenaMin = getArenaMin();
        Vector arenaMax = getArenaMax();
        if (isTemplateCaptured() || hasCopyLayout()) validateCopies();
        if (timer < 30
                || timer > 600
                || freezeSeconds < 1
                || freezeSeconds > 15
                || heatSeconds < 1
                || heatSeconds > 10
                || itemRespawnSeconds < 1
                || itemRespawnSeconds > 60
                || pointsPerKill < 0
                || pointsPerKill > 1000)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("frostbite-config.validate-1"));
        if (rankPointsPerPlayer == null
                || rankPointsPerPlayer.size() > 16
                || rankPointsPerPlayer.stream()
                        .anyMatch(points -> points == null || points < 0 || points > 1000))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("frostbite-config.validate-2"));
        if (arenaMin == null
                || arenaMax == null
                || copySpacing < 64
                || copySpacing > 4096
                || arenaMin.getX() >= arenaMax.getX()
                || arenaMin.getY() >= arenaMax.getY()
                || arenaMin.getZ() >= arenaMax.getZ()
                || !hasCopyLayout()
                        && (arenaMax.getX() - arenaMin.getX() >= copySpacing
                                || arenaMax.getZ() - arenaMin.getZ() >= copySpacing))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("frostbite-config.validate-3"));
        if (spawnPoints.size() < 16
                || spawnPoints.size() > 128
                || itemPoints.isEmpty()
                || itemPoints.size() > 128)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("frostbite-config.validate-4"));
        for (String p :
                java.util.stream.Stream.concat(spawnPoints.stream(), itemPoints.stream())
                        .toList()) {
            var point = ConfiguredLocation.read(p).requireWorld(worldName);
            if (!point.toVector().isInAABB(arenaMin, arenaMax))
                throw new IllegalArgumentException(
                        MessageConfig.codeText("frostbite-config.validate-5", p));
        }
    }
}
