package ink.ziip.championshipscore.games.skyisland.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.games.skyisland.geometry.SkyIslandMapGeometry;
import ink.ziip.championshipscore.games.skyisland.model.SkyIslandSettings;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.List;

@Getter
@Setter
public class SkyIslandConfig extends BaseGameConfig {
    private final GameTypeEnum game;
    private final String folderName;
    private final String resourceName;

    public SkyIslandConfig(@NotNull RuntimePlugin plugin, GameTypeEnum game, String areaName) {
        super(plugin, areaName);
        if (game != GameTypeEnum.SkyWars && game != GameTypeEnum.SkyBlockle)
            throw new IllegalArgumentException(game.name());
        this.game = game;
        folderName = "games/" + game.commandName() + "/";
        resourceName = game.commandName() + "/map.yml";
    }

    @Override
    protected void loadCustomFileOptions() {
        super.loadCustomFileOptions();
        settings = SkyIslandSettings.from(this);
    }

    @lombok.Setter(lombok.AccessLevel.NONE)
    private SkyIslandSettings settings;

    @Override
    public GameTypeEnum gameType() {
        return game;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @ConfigOption(path = "bounds.min")
    private Vector areaPos1;

    @ConfigOption(path = "bounds.max")
    private Vector areaPos2;

    @ConfigOption(path = "spawns.spectator")
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "boundary-center-point")
    private ConfiguredLocation boundaryCenterPoint;

    public Location getBoundaryCenterPoint() {
        return resolveLocation(boundaryCenterPoint);
    }

    public void setBoundaryCenterPoint(Location value) {
        this.boundaryCenterPoint = captureLocation(value);
    }

    @ConfigOption(path = "team-spawn-points")
    private List<ConfiguredLocation> teamSpawnPoints;

    @ConfigOption(path = "glass-cage")
    private boolean glassCage;

    @ConfigOption(path = "boundary.default-height")
    private Integer boundaryDefaultHeight;

    @ConfigOption(path = "boundary.middle-height")
    private Integer boundaryMiddleHeight;

    @ConfigOption(path = "boundary.lowest-height")
    private Integer boundaryLowestHeight;

    @ConfigOption(path = "boundary.radius")
    private Integer boundaryRadius;

    @ConfigOption(path = "shrink-time")
    private List<String> shrinkTime;

    @ConfigOption(path = "time.disable-health-regain")
    private Integer timeDisableHealthRegain;

    @ConfigOption(path = "time.spawn-happy-ghast", nullable = true)
    private Integer spawnHappyGhast;

    public @NotNull SkyIslandMapGeometry resolveMapGeometry() {
        return SkyIslandMapGeometry.from(this);
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return GameSpawnResolver.firstPoint(this.getTeamSpawnPoints());
    }

    public Vector getAreaPos1() {
        return resolveRuntimeVector(areaPos1);
    }

    public Vector getAreaPos2() {
        return resolveRuntimeVector(areaPos2);
    }

    /** Editable local values. Never feed a projected list back into the template. */
    public List<ConfiguredLocation> templateTeamSpawnPoints() {
        return teamSpawnPoints;
    }

    public List<ConfiguredLocation> getTeamSpawnPoints() {
        return runtimePoints(teamSpawnPoints);
    }

    @Override
    public List<Location> roundPreloadLocations() {
        var points = new java.util.ArrayList<>(super.roundPreloadLocations());
        points.add(getBoundaryCenterPoint());
        for (var raw : getTeamSpawnPoints())
            points.add(
                    ink.ziip.championshipscore.core.config.location.LocationConfig.readLocation(
                            raw));
        return points;
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int count = FormalCapacity.distinct(teamSpawnPoints);
        return new FormalCapacity(count, 4, count * 4, "team-spawn-points");
    }
}
