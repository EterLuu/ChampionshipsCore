package ink.ziip.championshipscore.games.laserbox.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.ArenaLayoutPlanner;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;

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
        return "laserbox/area.yml";
    }

    @Override
    public String getFolderName() {
        return "laserbox/";
    }

    @Override
    public int getLatestVersion() {
        return 5;
    }

    @ConfigOption(path = "world-name", nullable = true)
    private String worldName;

    @ConfigOption(path = "timer")
    private int timer = 90;

    /** Number of independently runnable arenas using this map's geometry. */
    @ConfigOption(path = "copy-count")
    private int copyCount = 1;

    @ConfigOption(path = "copy-layout.origin", nullable = true)
    private Vector copyLayoutOrigin;

    @ConfigOption(path = "copy-layout.step", nullable = true)
    private Vector copyLayoutStep;

    @ConfigOption(path = "copy-layout.size", nullable = true)
    private Vector copySize;

    @ConfigOption(path = "area-pos1", nullable = true)
    private Vector areaPos1;

    @ConfigOption(path = "area-pos2", nullable = true)
    private Vector areaPos2;

    @ConfigOption(path = "right-spawn-point", nullable = true)
    private Location rightSpawnPoint;

    @ConfigOption(path = "left-spawn-point", nullable = true)
    private Location leftSpawnPoint;

    @ConfigOption(path = "spectator-spawn-point", nullable = true)
    private Location spectatorSpawnPoint;

    @ConfigOption(path = "supply-points")
    private List<String> supplyPoints = List.of();

    @ConfigOption(path = "shield-hits")
    private int shieldHits = 1;

    @ConfigOption(path = "scoring.kill")
    private int killPoints = 15;

    @ConfigOption(path = "scoring.win")
    private int winPoints = 40;

    @ConfigOption(path = "scoring.draw")
    private int drawPoints = 15;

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
        result.setWorld(Bukkit.getWorld(getConfiguredWorld()));
        return result;
    }

    public List<Location> supplies() {
        World world = Bukkit.getWorld(getConfiguredWorld());
        return supplyPoints.stream()
                .map(
                        raw -> {
                            Vector point = parseSupplyPoint(raw, getConfiguredWorld());
                            return point.toLocation(world);
                        })
                .toList();
    }

    public static Vector parseSupplyPoint(String raw, String worldName) {
        ConfiguredLocation point = ConfiguredLocation.read(raw);
        if (point == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("laser-box-config.parse-supply-point-1"));
        point.requireWorld(worldName);
        return new Vector(point.x(), point.y(), point.z());
    }

    public boolean contains(Location point) {
        if (point == null
                || point.getWorld() == null
                || !point.getWorld().getName().equals(getConfiguredWorld())
                || areaPos1 == null
                || areaPos2 == null) return false;
        return point.toVector()
                .isInAABB(
                        Vector.getMinimum(areaPos1, areaPos2),
                        Vector.getMaximum(areaPos1, areaPos2).add(new Vector(1, 1, 1)));
    }

    public void validate() {
        if (timer < 1
                || copyCount < 1
                || shieldHits < 1
                || shieldHits > 100
                || killPoints < 0
                || winPoints < 0
                || drawPoints < 0)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("laser-box-config.validate-1"));
        if (!contains(bind(rightSpawnPoint))
                || !contains(bind(leftSpawnPoint))
                || !contains(bind(spectatorSpawnPoint)))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("laser-box-config.validate-2"));
        if (supplyPoints.isEmpty() || supplies().stream().anyMatch(p -> !contains(p)))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("laser-box-config.validate-3"));
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return GameSpawnResolver.first(this.getRightSpawnPoint(), this.getLeftSpawnPoint());
    }
}
