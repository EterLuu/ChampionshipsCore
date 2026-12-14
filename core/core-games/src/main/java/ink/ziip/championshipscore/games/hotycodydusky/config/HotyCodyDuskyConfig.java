package ink.ziip.championshipscore.games.hotycodydusky.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.*;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.ArenaLayoutPlanner;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.core.game.arena.ConfiguredArenaGrid;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** One map definition, one match owner, and a main arena with translated physical copies. */
@Getter
@Setter
public class HotyCodyDuskyConfig extends BaseGameConfig {
    private final String resourceName = "hotycodydusky/template.yml";
    private final String folderName = "hotycodydusky/";

    public HotyCodyDuskyConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public int getLatestVersion() {
        return 4;
    }

    @ConfigOption(path = "area-pos1", nullable = true)
    private Vector areaPos1;

    @ConfigOption(path = "area-pos2", nullable = true)
    private Vector areaPos2;

    @ConfigOption(path = "spectator-spawn-point", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "copy-spawn", nullable = true)
    private ConfiguredLocation copySpawn;

    public Location getCopySpawn() {
        return resolveLocation(copySpawn);
    }

    public void setCopySpawn(Location value) {
        this.copySpawn = captureLocation(value);
    }

    @ConfigOption(path = "copies")
    private int copies;

    @ConfigOption(path = "copy-size", nullable = true)
    private Vector copySize;

    @ConfigOption(path = "copy-layout", nullable = true)
    private ConfigurationSection copyLayout;

    @ConfigOption(path = "spawn-points")
    private List<String> spawnPoints = new ArrayList<>();

    @ConfigOption(path = "item-spawns")
    private List<Vector> itemSpawns = new ArrayList<>();

    @ConfigOption(path = "safe-floor-offset", nullable = true)
    private Integer safeFloorOffset;

    @ConfigOption(path = "extended-items")
    private boolean extendedItems;

    @ConfigOption(path = "quicksand")
    private List<Vector> quicksand = new ArrayList<>();

    @ConfigOption(path = "escape-rope", nullable = true)
    private Vector escapeRope;

    @ConfigOption(path = "meteor-spawns")
    private List<Vector> meteorSpawns = new ArrayList<>();

    @ConfigOption(path = "elevator-base", nullable = true)
    private Vector elevatorBase;

    @ConfigOption(path = "ceiling-offset", nullable = true)
    private Integer ceilingOffset;

    @ConfigOption(path = "copy-bounds")
    private List<Map<String, Object>> copyBounds = new ArrayList<>();

    public ArenaGrid getCopyGrid() {
        if (copyLayout != null && copyLayout.isList("origins")) {
            var entries = copyLayout.getList("origins");
            return new ConfiguredArenaGrid(
                    entries.stream().map(ArenaLayoutPlanner::readVector).toList());
        }
        Vector origin = copyLayout == null ? null : copyLayout.getVector("origin");
        Vector step = copyLayout == null ? null : copyLayout.getVector("step");
        if (origin == null)
            origin =
                    areaPos1 == null || areaPos2 == null
                            ? new Vector()
                            : Vector.getMinimum(areaPos1, areaPos2);
        if (step == null)
            step = copySize == null ? new Vector(192, 0, 0) : ArenaLayoutPlanner.rowStep(copySize);
        return new RowArenaGrid(origin, step);
    }

    public ArenaGrid prepareCopyGrid(Vector size) {
        copySize = size.clone();
        Vector origin =
                areaPos1 == null || areaPos2 == null
                        ? new Vector()
                        : Vector.getMinimum(areaPos1, areaPos2);
        configuration.set("copy-layout", null);
        copyLayout = configuration.createSection("copy-layout");
        copyLayout.set("origin", origin);
        copyLayout.set("step", ArenaLayoutPlanner.rowStep(size));
        copyBounds = new ArrayList<>();
        spawnPoints = new ArrayList<>();
        return getCopyGrid();
    }

    public List<BoundingBox> getCopyBoxes() {
        if (copies < 1 || copySize == null) return List.of();
        if (!copyBounds.isEmpty()) {
            if (copyBounds.size() != copies)
                throw new IllegalArgumentException(
                        MessageConfig.codeText("hoty-cody-dusky-config.get-copy-boxes-1"));
            return copyBounds.stream()
                    .map(
                            row -> {
                                Vector first = ArenaLayoutPlanner.readVector(row.get("pos1")),
                                        second = ArenaLayoutPlanner.readVector(row.get("pos2"));
                                Vector min = Vector.getMinimum(first, second),
                                        max =
                                                Vector.getMaximum(first, second)
                                                        .add(new Vector(1, 1, 1));
                                return new BoundingBox(
                                        min.getX(),
                                        min.getY(),
                                        min.getZ(),
                                        max.getX(),
                                        max.getY(),
                                        max.getZ());
                            })
                    .toList();
        }
        return ArenaPreparer.copyBoxes(getCopyGrid(), copies, copySize);
    }

    public Location getPlayerSpawnPoint() {
        return copies < 1 ? null : spawn(0);
    }

    public Location spawn(int arena) {
        if (arena < 0 || arena >= copies)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("hoty-cody-dusky-config.spawn-1"));
        if (!spawnPoints.isEmpty()) {
            if (spawnPoints.size() != copies)
                throw new IllegalArgumentException(
                        MessageConfig.codeText("hoty-cody-dusky-config.spawn-2"));
            return LocationConfig.readLocation(spawnPoints.get(arena));
        }
        return copySpawn == null ? null : getCopySpawn().add(getCopyGrid().delta(arena));
    }

    public void validateLayout() {
        if (copies < 1
                || copies > 64
                || copySize == null
                || copySize.getX() < 1
                || copySize.getY() < 1
                || copySize.getZ() < 1
                || !Double.isFinite(copySize.getX())
                || !Double.isFinite(copySize.getY())
                || !Double.isFinite(copySize.getZ())) {
            throw new IllegalArgumentException(
                    MessageConfig.codeText("hoty-cody-dusky-config.validate-layout-1"));
        }
        if (copyLayout == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("hoty-cody-dusky-config.validate-layout-2"));
        if (copyLayout.isList("origins") && copyLayout.getList("origins").size() != copies)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("hoty-cody-dusky-config.validate-layout-3"));
        if (!spawnPoints.isEmpty() && spawnPoints.size() != copies)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("hoty-cody-dusky-config.spawn-2"));
        if (copySpawn == null && spawnPoints.isEmpty())
            throw new IllegalArgumentException(
                    MessageConfig.codeText("hoty-cody-dusky-config.validate-layout-4"));
        var boxes = getCopyBoxes();
        for (int i = 0; i < boxes.size(); i++) {
            var box = boxes.get(i);
            for (int j = 0; j < i; j++)
                if (box.overlaps(boxes.get(j)))
                    throw new IllegalArgumentException(
                            MessageConfig.codeText("hoty-cody-dusky-config.validate-layout-5"));
            if (!spawnPoints.isEmpty()) {
                var point =
                        ink.ziip.championshipscore.core.config.location.ConfiguredLocation.read(
                                        spawnPoints.get(i))
                                .requireWorld(getConfiguredWorld());
                if (!box.contains(new Vector(point.x(), point.y(), point.z())))
                    throw new IllegalArgumentException(
                            MessageConfig.codeText(
                                    "hoty-cody-dusky-config.validate-layout-7", (i + 1)));
            } else if (!box.contains(copySpawn.offset(getCopyGrid().delta(i)).toVector()))
                throw new IllegalArgumentException(
                        MessageConfig.codeText("hoty-cody-dusky-config.validate-layout-6"));
        }
    }

    @Override
    public boolean isPrepareReady() {
        try {
            validateLayout();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        return super.isPrepareReady()
                && isPrepareWorldBuilt()
                && !getConfiguredWorld().isBlank()
                && copies > 0
                && copySize != null
                && areaPos1 != null
                && areaPos2 != null
                && (copySpawn != null || spawnPoints.size() == copies)
                && spectatorSpawnPoint != null;
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return this.getPlayerSpawnPoint();
    }
}
