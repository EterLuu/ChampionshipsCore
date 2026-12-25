package ink.ziip.championshipscore.games.tgttos.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.games.tgttos.geometry.StartCells;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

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
    private final String resourceName = "tgttos/map.yml";
    private final String folderName = "games/tgttos/";

    public TGTTOSConfig(@NotNull RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.TGTTOS;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @ConfigOption(path = "countdown-block-disappearance.pos1", nullable = true)
    private Vector countdownBlockDisappearancePos1;

    @ConfigOption(path = "countdown-block-disappearance.pos2", nullable = true)
    private Vector countdownBlockDisappearancePos2;

    /** RANDOM, DOOR_EAST_WEST, DOOR_NORTH_SOUTH, DOOR_VERTICAL or DIRECT. */
    @ConfigOption(path = "countdown-block-disappearance.mode", nullable = true)
    private String countdownBlockDisappearanceMode = "RANDOM";

    @Override
    public Vector getCountdownBlockDisappearancePos1() {
        return resolveRuntimeVector(countdownBlockDisappearancePos1);
    }

    @Override
    public Vector getCountdownBlockDisappearancePos2() {
        return resolveRuntimeVector(countdownBlockDisappearancePos2);
    }

    @Override
    public void setCountdownBlockDisappearanceBounds(Vector first, Vector second) {
        countdownBlockDisappearancePos1 = first == null ? null : first.clone();
        countdownBlockDisappearancePos2 = second == null ? null : second.clone();
    }

    @Override
    public String getCountdownBlockDisappearanceMode() {
        return countdownBlockDisappearanceMode;
    }

    @Override
    public void setCountdownBlockDisappearanceMode(String mode) {
        countdownBlockDisappearanceMode = mode == null ? "RANDOM" : mode;
    }

    @ConfigOption(path = "bounds.min")
    private Vector areaPos1;

    @ConfigOption(path = "bounds.max")
    private Vector areaPos2;

    @Override
    protected boolean draftOption(String path) {
        return path.equals("area-type");
    }

    @ConfigOption(path = "area-type")
    private String areaType;

    @ConfigOption(path = "spawns.spectator")
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "monster-spawn-points")
    private List<ConfiguredLocation> monsterSpawnPoints;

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

    public void setPlayerSpawnYaw(Float value) {
        playerSpawnYaw = value == null ? null : LocationConfig.angle(value).floatValue();
    }

    public void setPlayerSpawnPitch(Float value) {
        playerSpawnPitch = value == null ? null : LocationConfig.angle(value).floatValue();
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        Vector first = this.getPlayerSpawnAreaPos1();
        Vector second = this.getPlayerSpawnAreaPos2();
        if (first == null || second == null) return null;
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
    public List<ConfiguredLocation> templateMonsterSpawnPoints() {
        return monsterSpawnPoints;
    }

    public List<ConfiguredLocation> getMonsterSpawnPoints() {
        return runtimePoints(monsterSpawnPoints);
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
        return points;
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        if (playerSpawnAreaPos1 == null || playerSpawnAreaPos2 == null)
            return FormalCapacity.players(0, "player-spawn-area-pos1/2");
        // Unbound templates have only geometry. Once bound, count usable cells.
        World world = GameSpawnResolver.world(this);
        if (world != null)
            return FormalCapacity.players(
                    StartCells.scan(world, getPlayerSpawnAreaPos1(), getPlayerSpawnAreaPos2())
                            .safe()
                            .size(),
                    "player-spawn-area-pos1/2");
        long width =
                1
                        + Math.abs(
                                (long) playerSpawnAreaPos1.getBlockX()
                                        - playerSpawnAreaPos2.getBlockX());
        long depth =
                1
                        + Math.abs(
                                (long) playerSpawnAreaPos1.getBlockZ()
                                        - playerSpawnAreaPos2.getBlockZ());
        return FormalCapacity.players(width * depth, "player-spawn-area-pos1/2");
    }
}
