package ink.ziip.championshipscore.games.laserbox.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.ArenaLayoutPlanner;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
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

    public Location bind(Location point) {
        if (point == null) return null;
        Location result = point.clone();
        result.setWorld(Bukkit.getWorld(runtimeWorldName()));
        return result;
    }

    public List<Location> supplies() {
        World world = Bukkit.getWorld(runtimeWorldName());
        return supplyPoints.stream()
                .map(
                        raw -> {
                            Vector point = parseSupplyPoint(raw, runtimeWorldName());
                            return resolveRuntimeVector(point).toLocation(world);
                        })
                .toList();
    }

    public static Vector parseSupplyPoint(Object raw, String worldName) {
        ConfiguredLocation point =
                raw instanceof ConfiguredLocation typed ? typed : ConfiguredLocation.read(raw);
        if (point == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.LaserBox.validation.missing-supply"));
        point.acceptWorld(worldName);
        return new Vector(point.x(), point.y(), point.z());
    }

    public boolean contains(Location point) {
        if (point == null
                || point.getWorld() == null
                || !point.getWorld().getName().equals(runtimeWorldName())
                || areaPos1 == null
                || areaPos2 == null) return false;
        return point.toVector()
                .isInAABB(
                        Vector.getMinimum(areaPos1, areaPos2),
                        Vector.getMaximum(areaPos1, areaPos2).add(new Vector(1, 1, 1)));
    }

    private boolean inside(ConfiguredLocation point) {
        return point != null
                && (point.world() == null
                        || runtimeWorldName().isBlank()
                        || runtimeWorldName().equals(point.world()))
                && areaPos1 != null
                && areaPos2 != null
                && point.toVector()
                        .isInAABB(
                                Vector.getMinimum(areaPos1, areaPos2),
                                Vector.getMaximum(areaPos1, areaPos2).add(new Vector(1, 1, 1)));
    }

    public void validate() {
        if (getTimer() < 1 || copyCount < 1)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.LaserBox.validation.invalid-settings"));
        if (!inside(rightSpawnPoint) || !inside(leftSpawnPoint) || !inside(spectatorSpawnPoint))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.LaserBox.validation.spawns-outside"));
        if (supplyPoints.isEmpty() || supplyPoints.stream().anyMatch(p -> !inside(p)))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.LaserBox.validation.supply-outside"));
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
