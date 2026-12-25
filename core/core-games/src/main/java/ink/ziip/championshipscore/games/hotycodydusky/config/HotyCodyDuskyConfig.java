package ink.ziip.championshipscore.games.hotycodydusky.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.*;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.ArenaLayoutPlanner;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.core.game.arena.ConfiguredArenaGrid;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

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
    private final String resourceName = "hotycodydusky/map.yml";
    private final String folderName = "games/hotycodydusky/";

    public HotyCodyDuskyConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.HotyCodyDusky;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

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

    @ConfigOption(path = "replication.spawn", nullable = true)
    private ConfiguredLocation copySpawn;

    public Location getCopySpawn() {
        return resolveLocation(copySpawn);
    }

    public void setCopySpawn(Location value) {
        this.copySpawn = captureLocation(value);
    }

    @ConfigOption(path = "replication.count")
    private int copies;

    @ConfigOption(path = "replication.size", nullable = true)
    private Vector copySize;

    @ConfigOption(path = "replication.origin", nullable = true)
    private Vector copyLayoutOrigin;

    @ConfigOption(path = "replication.step", nullable = true)
    private Vector copyLayoutStep;

    @ConfigOption(path = "replication.origins", nullable = true)
    private List<Vector> origins;

    public void setCopyLayout(ConfigurationSection layout) {
        copyLayoutOrigin = VectorConfig.read(layout.get("origin"));
        copyLayoutStep = VectorConfig.read(layout.get("step"));
        origins =
                layout.isList("origins")
                        ? layout.getList("origins").stream().map(VectorConfig::read).toList()
                        : null;
    }

    @ConfigOption(path = "spawn-points")
    private List<ConfiguredLocation> spawnPoints = new ArrayList<>();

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

    @ConfigOption(path = "item-allowlist", nullable = true)
    private List<String> itemAllowlist;

    public boolean pearlEnabled() {
        return itemAllowlist != null && itemAllowlist.stream().anyMatch("PEARL"::equalsIgnoreCase);
    }

    public int maxPlayableHeightAboveOrigin() {
        if (ceilingOffset != null) return ceilingOffset;
        double highest = 0;
        if (copySpawn != null || !spawnPoints.isEmpty()) {
            var grid = getCopyGrid();
            if (spawnPoints.isEmpty()) highest = copySpawn.y() - grid.origin(0).getY();
            else
                for (int i = 0; i < spawnPoints.size(); i++)
                    highest = Math.max(highest, spawnPoints.get(i).y() - grid.origin(i).getY());
        }
        for (var point : itemSpawns) highest = Math.max(highest, point.getY());
        for (var point : meteorSpawns) highest = Math.max(highest, point.getY());
        return highest > 0 ? (int) (Math.ceil(highest) + 16) : 12;
    }

    public boolean belowCeiling(double originY, double feetY) {
        return feetY < originY + maxPlayableHeightAboveOrigin();
    }

    @ConfigOption(path = "replication.bounds")
    private List<Map<String, Object>> copyBounds = new ArrayList<>();

    public boolean isPrebuilt() {
        return copies == 1 || !copyBounds.isEmpty();
    }

    public ArenaGrid getCopyGrid() {
        if (origins != null) return new ConfiguredArenaGrid(origins);
        if (!copyBounds.isEmpty())
            return new ConfiguredArenaGrid(
                    getCopyBoxes().stream().map(BoundingBox::getMin).toList());
        Vector origin = copyLayoutOrigin;
        Vector step = copyLayoutStep;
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
        origins = null;
        copyLayoutOrigin = origin;
        copyLayoutStep = ArenaLayoutPlanner.rowStep(size);
        copyBounds = new ArrayList<>();
        spawnPoints = new ArrayList<>();
        return getCopyGrid();
    }

    public List<BoundingBox> getCopyBoxes() {
        if (copies < 1) return List.of();
        if (!copyBounds.isEmpty()) {
            if (copyBounds.size() != copies)
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "studio.games.HotyCodyDusky.validation.boundary-count-mismatch"));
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
        if (copies == 1 && copySize == null && areaPos1 != null && areaPos2 != null)
            return List.of(
                    BoundingBox.of(
                            Vector.getMinimum(areaPos1, areaPos2),
                            Vector.getMaximum(areaPos1, areaPos2).add(new Vector(1, 1, 1))));
        return copySize == null
                ? List.of()
                : ArenaPreparer.copyBoxes(getCopyGrid(), copies, copySize);
    }

    public Location getPlayerSpawnPoint() {
        return copies < 1 ? null : spawn(0);
    }

    public Location spawn(int arena) {
        if (arena < 0 || arena >= copies)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.HotyCodyDusky.validation.copy-out-of-range"));
        if (!spawnPoints.isEmpty()) {
            if (spawnPoints.size() != copies)
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "studio.games.HotyCodyDusky.validation.spawn-count-mismatch"));
            return runtimePoint(spawnPoints.get(arena));
        }
        return copySpawn == null ? null : getCopySpawn().add(getCopyGrid().delta(arena));
    }

    private static void checkRelativeHeights(List<Vector> points, String key, int ceiling) {
        for (int i = 0; i < points.size(); i++) {
            double y = points.get(i).getY();
            if (!Double.isFinite(y) || y >= ceiling)
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "studio.games.HotyCodyDusky.validation.point-height",
                                key,
                                i + 1,
                                y,
                                ceiling));
        }
    }

    public void validateLayout() {
        if (copies < 1
                || copies > 64
                || !isPrebuilt() && copySize == null
                || copySize != null
                        && (copySize.getX() < 1
                                || copySize.getY() < 1
                                || copySize.getZ() < 1
                                || !Double.isFinite(copySize.getX())
                                || !Double.isFinite(copySize.getY())
                                || !Double.isFinite(copySize.getZ()))) {
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.HotyCodyDusky.validation.invalid-copy-dimensions"));
        }
        if (!isPrebuilt() && origins == null && copyLayoutOrigin == null && copyLayoutStep == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.HotyCodyDusky.validation.missing-layout"));
        if (origins != null && origins.size() != copies)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.HotyCodyDusky.validation.origin-count-mismatch"));
        if (!spawnPoints.isEmpty() && spawnPoints.size() != copies)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.HotyCodyDusky.validation.spawn-count-mismatch"));
        if (copySpawn == null && spawnPoints.isEmpty())
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.HotyCodyDusky.validation.missing-main-spawn"));
        var boxes = getCopyBoxes();
        if (boxes.size() != copies)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.HotyCodyDusky.validation.invalid-copy-dimensions"));
        int ceiling = maxPlayableHeightAboveOrigin();
        checkRelativeHeights(itemSpawns, "item-spawns", ceiling);
        checkRelativeHeights(meteorSpawns, "meteor-spawns", ceiling);
        var grid = getCopyGrid();
        for (int i = 0; i < boxes.size(); i++) {
            double originY = grid.origin(i).getY();
            double spawnY =
                    spawnPoints.isEmpty()
                            ? copySpawn.y() + grid.delta(i).getY()
                            : spawnPoints.get(i).y();
            if (!(spawnY < originY + ceiling)
                    || safeFloorOffset != null && !(originY + safeFloorOffset < spawnY))
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "studio.games.HotyCodyDusky.validation.spawn-height",
                                i + 1,
                                spawnY,
                                originY,
                                safeFloorOffset,
                                ceiling));
            var box = boxes.get(i);
            for (int j = 0; j < i; j++)
                if (box.overlaps(boxes.get(j)))
                    throw new IllegalArgumentException(
                            MessageConfig.codeText(
                                    "studio.games.HotyCodyDusky.validation.overlapping-copies"));
            if (!spawnPoints.isEmpty()) {
                var point = spawnPoints.get(i).acceptWorld(runtimeWorldName());
                if (!box.contains(new Vector(point.x(), point.y(), point.z())))
                    throw new IllegalArgumentException(
                            MessageConfig.codeText(
                                    "studio.games.HotyCodyDusky.validation.copy-spawn-outside",
                                    (i + 1)));
            } else if (!box.contains(copySpawn.offset(getCopyGrid().delta(i)).toVector()))
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "studio.games.HotyCodyDusky.validation.main-spawn-outside"));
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
                && (isPrebuilt() || isPrepareWorldBuilt())
                && copies > 0
                && (isPrebuilt() || copySize != null)
                && (!copyBounds.isEmpty() || areaPos1 != null && areaPos2 != null)
                && (copySpawn != null || spawnPoints.size() == copies)
                && spectatorSpawnPoint != null;
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return this.getPlayerSpawnPoint();
    }

    @ConfigOption(path = "formal-max-players-per-arena", nullable = true)
    private Integer formalMaxPlayersPerArena;

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int available =
                spawnPoints != null && !spawnPoints.isEmpty()
                        ? Math.min(copies, FormalCapacity.distinct(spawnPoints))
                        : copySpawn == null ? 0 : copies;
        int limit = formalMaxPlayersPerArena == null ? 16 : formalMaxPlayersPerArena;
        return FormalCapacity.players(
                (long) Math.min(available, selectedArenas) * limit,
                available < selectedArenas
                        ? "replication.spawn / spawn-points"
                        : "formal-max-players-per-arena × replication.count");
    }

    @Override
    public FormalCapacity formalCapacity(List<Integer> selected) {
        if ((spawnPoints != null && !spawnPoints.isEmpty())
                && !FormalCapacity.distinctSelected(spawnPoints, selected))
            return FormalCapacity.players(0, "spawn-points");
        return formalCapacity(selected.size());
    }
}
