package ink.ziip.championshipscore.games.tntrun.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.ArenaLayoutPlanner;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.games.tntrun.geometry.TNTRunLayout;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Getter
@Setter
public class TNTRunConfig extends BaseGameConfig {
    private final String resourceName = "tntrun/map.yml";
    private final String folderName = "games/tntrun/";

    public TNTRunConfig(RuntimePlugin championshipsCore, String areaName) {
        super(championshipsCore, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.TNTRun;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @ConfigOption(path = "bounds.min")
    private Vector areaPos1;

    @ConfigOption(path = "bounds.max")
    private Vector areaPos2;

    /** Optional absolute elimination height. Studio can explicitly inherit the source floor. */
    @ConfigOption(path = "elimination-y", nullable = true)
    private Double eliminationY;

    /** Legacy maps missing a required height stay closed until an editor opts into inheritance. */
    @ConfigOption(path = "prepare.inherit-elimination-y", nullable = true)
    private Boolean inheritEliminationY;

    public void inheritEliminationHeight() {
        eliminationY = null;
        inheritEliminationY = true;
    }

    public boolean hasEliminationHeight() {
        return eliminationY != null
                ? Double.isFinite(eliminationY)
                : Boolean.TRUE.equals(inheritEliminationY);
    }

    @Override
    protected void configureDraft() {
        inheritEliminationHeight();
    }

    @ConfigOption(path = "spawns.spectator")
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    /** Optional explicit per-copy spawns; when empty, stamped copies derive them from copy 0. */
    @ConfigOption(path = "spawn-points")
    private List<ConfiguredLocation> spawnPoints;

    /**
     * Copy-0 spawn point; every copy's spawn is this shifted by {@link TNTRunLayout#delta(int)}.
     */
    @ConfigOption(path = "replication.spawn", nullable = true)
    private ConfiguredLocation copySpawn;

    public Location getCopySpawn() {
        return resolveLocation(copySpawn);
    }

    public void setCopySpawn(Location value) {
        this.copySpawn = captureLocation(value);
    }

    /** Number of arena copies stamped by {@code prepare}; drives how many spawns are derived. */
    @ConfigOption(path = "replication.count", nullable = true)
    private int copies;

    /** Block dimensions of one copy (the schematic size), recorded by {@code prepare}. */
    @ConfigOption(path = "replication.size", nullable = true)
    private Vector copySize;

    @ConfigOption(path = "replication.origin", nullable = true)
    private Vector copyLayoutOrigin;

    @ConfigOption(path = "replication.step", nullable = true)
    private Vector copyLayoutStep;

    public ArenaGrid getCopyGrid() {
        Vector origin = copyLayoutOrigin == null ? TNTRunLayout.FIRST : copyLayoutOrigin;
        Vector step = copyLayoutStep == null ? TNTRunLayout.STEP : copyLayoutStep;
        return new RowArenaGrid(resolveRuntimeVector(origin), step);
    }

    public ArenaGrid prepareCopyGrid(Vector size) {
        copyLayoutOrigin =
                areaPos1 == null || areaPos2 == null
                        ? TNTRunLayout.FIRST.clone()
                        : Vector.getMinimum(areaPos1, areaPos2);
        copyLayoutStep = ArenaLayoutPlanner.rowStep(size);
        copySize = size.clone();
        spawnPoints = new ArrayList<>();
        return getCopyGrid();
    }

    /**
     * Per-copy bounding boxes (one tight box per sub-arena), derived from the grid + {@link
     * #copySize}. Empty until the prepare flow has stamped the current per-copy geometry. Each
     * copy's players are bounded by their own sub-arena rather than one box spanning the gaps.
     */
    public List<BoundingBox> getCopyBoxes() {
        if (copies <= 0 || copySize == null) return Collections.emptyList();
        return ArenaPreparer.copyBoxes(getCopyGrid(), copies, copySize);
    }

    /**
     * A TNT Run map is playable only after the current prepare flow has recorded every
     * generated-map field. Old documents missing both an explicit height and the inheritance choice
     * must still be repaired in the editor.
     */
    @Override
    public boolean isPrepareReady() {
        return super.isPrepareReady()
                && isPrepareWorldBuilt()
                && areaPos1 != null
                && areaPos2 != null
                && hasEliminationHeight()
                && copies > 0
                && copySize != null
                && copyLayoutOrigin != null
                && copyLayoutStep != null
                && copySpawn != null
                && spectatorSpawnPoint != null;
    }

    /** Suggested value shown by the editor before an explicit elimination height is entered. */
    public double getDefaultEliminationY() {
        List<BoundingBox> boxes = getCopyBoxes();
        if (!boxes.isEmpty())
            return boxes.stream().mapToDouble(BoundingBox::getMinY).min().orElseThrow();
        if (areaPos1 != null && areaPos2 != null) return Math.min(areaPos1.getY(), areaPos2.getY());
        return getCopyGrid().origin(0).getY();
    }

    /** Keeps the template's horizontal/top limits and applies the configured elimination height. */
    public boolean isInsidePlayerBounds(Vector point) {
        return isInsidePlayerBounds(
                point, java.util.stream.IntStream.range(0, getCopyBoxes().size()).boxed().toList());
    }

    public boolean isInsidePlayerBounds(Vector point, List<Integer> selectedCopies) {
        if (point == null || !hasEliminationHeight()) return false;
        List<BoundingBox> boxes = getCopyBoxes();
        for (int index : selectedCopies) {
            if (index < 0 || index >= boxes.size()) return false;
            BoundingBox box = boxes.get(index);
            if (point.getX() >= box.getMinX()
                    && point.getX() < box.getMaxX()
                    && point.getZ() >= box.getMinZ()
                    && point.getZ() < box.getMaxZ()
                    && point.getY() >= (eliminationY == null ? box.getMinY() : eliminationY)
                    && point.getY() < box.getMaxY()) return true;
        }
        return false;
    }

    @ConfigOption(path = "floor-grace-ticks", nullable = true)
    private Integer floorGraceTicks;

    public int getFloorGraceTicks() {
        return floorGraceTicks == null ? 25 : Math.max(0, floorGraceTicks);
    }

    /**
     * Explicit points override the derived anchor only if the entire set fits the current grid. A
     * set authored in copy zero is translated together to the other copies.
     */
    public List<ConfiguredLocation> spawnAnchors(int index) {
        var points = getSpawnPoints();
        var boxes = getCopyBoxes();
        if (points != null
                && !points.isEmpty()
                && (copySpawn == null || boxes.isEmpty() || fitsGrid(points, boxes))) {
            if (index < boxes.size()) {
                var local =
                        points.stream()
                                .filter(p -> boxes.get(index).contains(p.toVector()))
                                .toList();
                if (!local.isEmpty()) return local;
                if (points.stream().allMatch(p -> boxes.getFirst().contains(p.toVector())))
                    return points.stream().map(p -> p.offset(getCopyGrid().delta(index))).toList();
            } else if (index < points.size()) return List.of(points.get(index));
        }
        return List.of(runtimeCoordinates(copySpawn).offset(getCopyGrid().delta(index)));
    }

    private static boolean fitsGrid(List<ConfiguredLocation> points, List<BoundingBox> boxes) {
        return points.stream()
                .allMatch(p -> boxes.stream().anyMatch(b -> b.contains(p.toVector())));
    }

    public List<ConfiguredLocation> getPlayerSpawnPoints() {
        if (copySpawn == null || copies <= 0) return getSpawnPoints();
        List<ConfiguredLocation> derived = new ArrayList<>();
        for (int i = 0; i < copies; i++) derived.add(spawnAnchors(i).getFirst());
        return derived;
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return GameSpawnResolver.firstPoint(this.getPlayerSpawnPoints());
    }

    public Vector getAreaPos1() {
        return resolveRuntimeVector(areaPos1);
    }

    public Vector getAreaPos2() {
        return resolveRuntimeVector(areaPos2);
    }

    public Vector getCopyLayoutOrigin() {
        return resolveRuntimeVector(copyLayoutOrigin);
    }

    public List<ConfiguredLocation> getSpawnPoints() {
        return runtimePoints(spawnPoints);
    }

    @Override
    public List<Location> roundPreloadLocations() {
        var points = new ArrayList<>(super.roundPreloadLocations());
        for (var raw : getPlayerSpawnPoints())
            points.add(
                    ink.ziip.championshipscore.core.config.location.LocationConfig.readLocation(
                            raw));
        return points;
    }

    @ConfigOption(path = "formal-max-players-per-arena", nullable = true)
    private Integer formalMaxPlayersPerArena;

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int available =
                copySpawn != null && copies > 0 ? copies : FormalCapacity.distinct(spawnPoints);
        int limit = formalMaxPlayersPerArena == null ? 16 : formalMaxPlayersPerArena;
        return FormalCapacity.players(
                (long) Math.min(available, selectedArenas) * limit,
                available < selectedArenas
                        ? "replication.spawn / spawn-points"
                        : "formal-max-players-per-arena × replication.count");
    }

    @Override
    public FormalCapacity formalCapacity(List<Integer> selected) {
        if ((copySpawn == null || copies <= 0)
                && !FormalCapacity.distinctSelected(spawnPoints, selected))
            return FormalCapacity.players(0, "spawn-points");
        return formalCapacity(selected.size());
    }
}
