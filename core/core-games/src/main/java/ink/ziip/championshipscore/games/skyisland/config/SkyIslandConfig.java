package ink.ziip.championshipscore.games.skyisland.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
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
        folderName = game.commandName() + "/";
        resourceName = folderName + "area.yml";
    }

    @Override
    protected void loadCustomFileOptions() {
        super.loadCustomFileOptions();
        settings = SkyIslandSettings.from(this);
    }

    @lombok.Setter(lombok.AccessLevel.NONE)
    private SkyIslandSettings settings;

    @Override
    public int getLatestVersion() {
        return 6;
    }

    @ConfigOption(path = "timer")
    private int timer;

    @ConfigOption(path = "area-pos1")
    private Vector areaPos1;

    @ConfigOption(path = "area-pos2")
    private Vector areaPos2;

    @ConfigOption(path = "spectator-spawn-point")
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
    private List<String> teamSpawnPoints;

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

    @ConfigOption(path = "scoring.kill")
    private int killPoints = 40;

    @ConfigOption(path = "scoring.survive")
    private int survivalPoints = 50;

    @ConfigOption(path = "scoring.player-elimination-survival")
    private int playerEliminationSurvivalPoints = 8;

    @ConfigOption(path = "scoring.team-elimination-survival")
    private int teamEliminationSurvivalPoints = 4;

    public @NotNull SkyIslandMapGeometry resolveMapGeometry() {
        return SkyIslandMapGeometry.from(this);
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return GameSpawnResolver.firstString(this.getTeamSpawnPoints());
    }

    public Vector getAreaPos1() {
        return resolveRuntimeVector(areaPos1);
    }

    public Vector getAreaPos2() {
        return resolveRuntimeVector(areaPos2);
    }

    /** Editable local values. Never feed a projected list back into the template. */
    public List<String> templateTeamSpawnPoints() {
        return teamSpawnPoints;
    }

    public List<String> getTeamSpawnPoints() {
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
}
