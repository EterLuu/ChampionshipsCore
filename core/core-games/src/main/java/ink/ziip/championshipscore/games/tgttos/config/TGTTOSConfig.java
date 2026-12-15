package ink.ziip.championshipscore.games.tgttos.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.List;

@Getter
@Setter
public class TGTTOSConfig extends BaseGameConfig {
    private final String resourceName = "tgttos/area.yml";
    private final String folderName = "tgttos/";

    public TGTTOSConfig(@NotNull RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public int getLatestVersion() {
        return 4;
    }

    @ConfigOption(path = "timer")
    private int timer;

    @ConfigOption(path = "area-pos1")
    private Vector areaPos1;

    @ConfigOption(path = "area-pos2")
    private Vector areaPos2;

    @Override
    protected boolean draftOption(String path) {
        return path.equals("area-type");
    }

    @ConfigOption(path = "area-type")
    private String areaType;

    @ConfigOption(path = "spectator-spawn-point")
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "monster-spawn-points")
    private List<String> monsterSpawnPoints;

    @ConfigOption(path = "chicken-spawn-area-pos1", nullable = true)
    private Vector chickenSpawnAreaPos1;

    @ConfigOption(path = "chicken-spawn-area-pos2", nullable = true)
    private Vector chickenSpawnAreaPos2;

    @ConfigOption(path = "player-spawn-area-pos1", nullable = true)
    private Vector playerSpawnAreaPos1;

    @ConfigOption(path = "player-spawn-area-pos2", nullable = true)
    private Vector playerSpawnAreaPos2;

    @ConfigOption(path = "player-spawn-yaw", nullable = true)
    private Float playerSpawnYaw;

    @ConfigOption(path = "player-spawn-pitch", nullable = true)
    private Float playerSpawnPitch;

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        Vector first = this.getPlayerSpawnAreaPos1();
        Vector second = this.getPlayerSpawnAreaPos2();
        if (first == null || second == null)
            return GameSpawnResolver.firstString(getLegacyPlayerSpawnPoints());
        World world = GameSpawnResolver.world(this);
        if (world == null) return null;
        double x =
                (Math.min(first.getX(), second.getX()) + Math.max(first.getX(), second.getX()))
                                / 2.0
                        + 0.5;
        double y = Math.max(first.getY(), second.getY()) + 1.0;
        double z =
                (Math.min(first.getZ(), second.getZ()) + Math.max(first.getZ(), second.getZ()))
                                / 2.0
                        + 0.5;
        return new Location(
                world,
                x,
                y,
                z,
                this.getPlayerSpawnYaw() == null ? 0f : this.getPlayerSpawnYaw(),
                this.getPlayerSpawnPitch() == null ? 0f : this.getPlayerSpawnPitch());
    }

    public Vector getAreaPos1() {
        return resolveRuntimeVector(areaPos1);
    }

    public Vector getAreaPos2() {
        return resolveRuntimeVector(areaPos2);
    }

    public Vector getPlayerSpawnAreaPos1() {
        return resolveRuntimeVector(playerSpawnAreaPos1);
    }

    public Vector getPlayerSpawnAreaPos2() {
        return resolveRuntimeVector(playerSpawnAreaPos2);
    }

    public Vector getChickenSpawnAreaPos1() {
        return resolveRuntimeVector(chickenSpawnAreaPos1);
    }

    public Vector getChickenSpawnAreaPos2() {
        return resolveRuntimeVector(chickenSpawnAreaPos2);
    }

    /** Editable local values. Never feed a projected list back into the template. */
    public List<String> templateMonsterSpawnPoints() {
        return monsterSpawnPoints;
    }

    public List<String> getMonsterSpawnPoints() {
        return runtimePoints(monsterSpawnPoints);
    }

    public List<String> getLegacyPlayerSpawnPoints() {
        return legacyPoints("legacy-player-spawn-points");
    }

    public List<String> getLegacyChickenSpawnPoints() {
        return legacyPoints("legacy-chicken-spawn-points");
    }

    private List<String> legacyPoints(String key) {
        return configuration == null ? List.of() : runtimePoints(configuration.getStringList(key));
    }

    @Override
    public List<Location> roundPreloadLocations() {
        var points = new java.util.ArrayList<>(super.roundPreloadLocations());
        var world = GameSpawnResolver.world(this);
        for (var point :
                java.util.Arrays.asList(
                        getPlayerSpawnAreaPos1(),
                        getPlayerSpawnAreaPos2(),
                        getChickenSpawnAreaPos1(),
                        getChickenSpawnAreaPos2()))
            if (point != null) points.add(point.toLocation(world));
        for (var list : List.of(getLegacyPlayerSpawnPoints(), getLegacyChickenSpawnPoints()))
            for (var raw : list)
                points.add(
                        ink.ziip.championshipscore.core.config.location.LocationConfig.readLocation(
                                raw));
        return points;
    }
}
