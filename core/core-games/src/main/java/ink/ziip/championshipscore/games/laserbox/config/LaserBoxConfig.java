package ink.ziip.championshipscore.games.laserbox.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.ArenaLayoutPlanner;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.List;

@Getter
@Setter
public final class LaserBoxConfig extends BaseGameConfig {
    public LaserBoxConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public String getResourceName() {
        return "laserbox/map.yml";
    }

    @Override
    public String getFolderName() {
        return "games/laserbox/";
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.LaserBox;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    /** Number of independently runnable arenas using this map's geometry. */
    @ConfigOption(path = "replication.count")
    private int copyCount = 1;

    @ConfigOption(path = "replication.origin", nullable = true)
    private Vector copyLayoutOrigin;

    @ConfigOption(path = "replication.step", nullable = true)
    private Vector copyLayoutStep;

    @ConfigOption(path = "replication.size", nullable = true)
    private Vector copySize;

    @ConfigOption(path = "bounds.min", nullable = true)
    private Vector areaPos1;

    @ConfigOption(path = "bounds.max", nullable = true)
    private Vector areaPos2;

    @ConfigOption(path = "right-spawn-point", nullable = true)
    private ConfiguredLocation rightSpawnPoint;

    public Location getRightSpawnPoint() {
        return resolveLocation(rightSpawnPoint);
    }

    public void setRightSpawnPoint(Location value) {
        this.rightSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "left-spawn-point", nullable = true)
    private ConfiguredLocation leftSpawnPoint;

    public Location getLeftSpawnPoint() {
        return resolveLocation(leftSpawnPoint);
    }

    public void setLeftSpawnPoint(Location value) {
        this.leftSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "supply-points")
    private List<ConfiguredLocation> supplyPoints = List.of();

    @Setter(lombok.AccessLevel.NONE)
    private LaserBoxLesson lesson;

    @Override
    protected void readSettings(MapSettings settings) {
        if (getTimer() < 1) settings.reject("timer");
        if (copyCount < 1) settings.reject("replication.count");
        var bounds = settings.box("bounds");
        if (!inside(bounds, rightSpawnPoint)) settings.reject("right-spawn-point");
        if (!inside(bounds, leftSpawnPoint)) settings.reject("left-spawn-point");
        if (!inside(bounds, spectatorSpawnPoint)) settings.reject("spawns.spectator");
        if (supplyPoints.isEmpty()) settings.reject("supply-points");
        for (int i = 0; i < supplyPoints.size(); i++)
            if (!inside(bounds, supplyPoints.get(i))) settings.reject("supply-points[" + i + "]");
        lesson = LaserBoxLesson.read(settings);
    }

    public ArenaGrid getCopyGrid() {
        Vector origin =
                copyLayoutOrigin != null
                        ? copyLayoutOrigin
                        : areaPos1 != null && areaPos2 != null
                                ? Vector.getMinimum(areaPos1, areaPos2)
                                : new Vector();
        Vector step = copyLayoutStep != null ? copyLayoutStep : copyStep();
        return new RowArenaGrid(origin, step);
    }

    public ArenaGrid prepareCopyGrid(Vector size) {
        copyLayoutOrigin =
                areaPos1 == null || areaPos2 == null
                        ? new Vector()
                        : Vector.getMinimum(areaPos1, areaPos2);
        copySize = size.clone();
        copyLayoutStep = ArenaLayoutPlanner.rowStep(size);
        return getCopyGrid();
    }

    private Vector copyStep() {
        double width =
                copySize != null
                        ? copySize.getX()
                        : areaPos1 != null && areaPos2 != null
                                ? Math.abs(areaPos1.getX() - areaPos2.getX()) + 1
                                : 0;
        return new Vector(Math.max(64, width + 32), 0, 0);
    }

    public List<Location> supplies() {
        return supplyPoints.stream().map(this::resolveRuntimeLocation).toList();
    }

    public boolean contains(Location point) {
        return point != null
                && point.getWorld() != null
                && point.getWorld().getName().equals(runtimeWorldName())
                && areaPos1 != null
                && areaPos2 != null
                && BlockBox.between(areaPos1, areaPos2).contains(point.toVector());
    }

    private static boolean inside(BlockBox bounds, ConfiguredLocation point) {
        return point != null && (bounds == null || bounds.contains(point.toVector()));
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return GameSpawnResolver.first(this.getRightSpawnPoint(), this.getLeftSpawnPoint());
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        boolean valid =
                rightSpawnPoint != null
                        && leftSpawnPoint != null
                        && !rightSpawnPoint.toVector().equals(leftSpawnPoint.toVector());
        return FormalCapacity.sides(
                Math.min(copyCount, selectedArenas),
                valid ? FormalCapacity.ANY : 0,
                "replication.count / left-spawn-point,right-spawn-point");
    }
}
