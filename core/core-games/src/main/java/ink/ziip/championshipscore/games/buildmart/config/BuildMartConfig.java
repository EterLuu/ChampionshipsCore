package ink.ziip.championshipscore.games.buildmart.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.SourceAnchoredRowArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.games.buildmart.geometry.BuildMartMapGeometry;
import ink.ziip.championshipscore.games.buildmart.geometry.BuildMartRowLayoutPlanner;
import ink.ziip.championshipscore.games.buildmart.mechanics.BuildMartJumpPads;
import ink.ziip.championshipscore.games.buildmart.model.BuildMartMaterialIsland;
import ink.ziip.championshipscore.games.buildmart.model.BuildMartMaterialManifest;
import ink.ziip.championshipscore.games.buildmart.model.BuildMartMaterialZone;
import ink.ziip.championshipscore.games.buildmart.runtime.BuildMartBase;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Per-map Build Mart configuration. Maps may share a physical world; geometry is split between the
 * hand-built central resource market and a single base template. Copy 0 is reserved for that
 * template; the playable team bases begin at copy 1 and runtime reset restores only this map's
 * configured regions.
 */
@Getter
@Setter
public class BuildMartConfig extends BaseGameConfig {
    private final String resourceName = "buildmart/map.yml";
    private final String folderName = "games/buildmart/";

    public BuildMartConfig(@NotNull RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.BuildMart;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @Override
    public Vector getAreaPos1() {
        return null;
    }

    @Override
    public Vector getAreaPos2() {
        return null;
    }

    /** Number of playable team bases physically stamped into this map (copies 1..N). */
    @ConfigOption(path = "replication.count")
    private int baseCount = 8;

    /** Build Mart team bases are placed in the configured row layout. */
    @ConfigOption(path = "replication.type")
    private String copyLayoutType = "ROW";

    @ConfigOption(path = "replication.source-origin", nullable = true)
    private Vector baseSourceOrigin;

    @ConfigOption(path = "replication.origin", nullable = true)
    private Vector copyLayoutGeneratedOrigin;

    @ConfigOption(path = "replication.step", nullable = true)
    private Vector copyLayoutStep;

    @ConfigOption(path = "replication.size", nullable = true)
    private Vector baseSchematicSize;

    public @NotNull ArenaGrid getBaseGrid() {
        if (!isRowLayout()) throw new IllegalStateException("replication.type must be ROW");
        Vector source = baseSourceOrigin == null ? new Vector(0, 100, 0) : baseSourceOrigin.clone();
        Vector generated =
                copyLayoutGeneratedOrigin == null ? source : copyLayoutGeneratedOrigin.clone();
        Vector step = copyLayoutStep == null ? new Vector(1, 0, 0) : copyLayoutStep.clone();
        return new SourceAnchoredRowArenaGrid(source, generated, step);
    }

    /**
     * Keeps copy 0 at the source schematic's original minimum corner and generates playable copies
     * east of all configured infrastructure in the row layout.
     */
    public @NotNull ArenaGrid prepareBaseGrid(
            @NotNull Vector baseOrigin, @NotNull Vector baseSize) {
        baseSourceOrigin = baseOrigin.clone();
        baseSchematicSize = baseSize.clone();
        copyLayoutGeneratedOrigin =
                BuildMartRowLayoutPlanner.generatedOrigin(
                        baseOrigin, configuredInfrastructureMaxX(baseOrigin, baseSize));
        copyLayoutStep = BuildMartRowLayoutPlanner.step(baseSize);
        return getBaseGrid();
    }

    public boolean isRowLayout() {
        return "ROW".equalsIgnoreCase(copyLayoutType);
    }

    /** New maps opt into row placement before their first schematic is captured. */
    @Override
    protected void configureDraft() {
        copyLayoutType = "ROW";
    }

    /**
     * Highest known infrastructure coordinate, used to keep a freshly generated row clear of the
     * hub.
     */
    public double configuredInfrastructureMaxX(
            @NotNull Vector baseOrigin, @NotNull Vector baseSize) {
        double max = baseOrigin.getX() + baseSize.getBlockX();
        max = maxX(max, hubPos1, hubPos2);
        max =
                maxX(
                        max,
                        spectatorSpawnPoint,
                        hubPortalPoint,
                        goldenDisplayPoint,
                        introductionSpawnPoint);
        for (BlockBox zone : jumpPads) max = maxX(max, zone.max());
        for (BuildMartMaterialZone zone : getMaterialZones()) max = Math.max(max, zone.maxX());
        for (Vector center : materialIslandCenters.values()) max = Math.max(max, center.getX());
        return max;
    }

    private static double maxX(double current, Vector... vectors) {
        double max = current;
        for (Vector vector : vectors) if (vector != null) max = Math.max(max, vector.getX());
        return max;
    }

    private static double maxX(double current, ConfiguredLocation... locations) {
        double max = current;
        for (ConfiguredLocation location : locations)
            if (location != null) max = Math.max(max, location.x());
        return max;
    }

    /**
     * Records copy 0's real selection corner and invalidates copies made from an older template.
     */
    public void recordBaseTemplateOrigin(@NotNull Vector baseOrigin) {
        baseSourceOrigin = baseOrigin.clone();
        prepareWorldBuilt = false;
        saveOptions();
    }

    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    /** Hub bounding box: inside it flight is disabled and block placement is blocked. */
    @ConfigOption(path = "bounds.min", nullable = true)
    private Vector hubPos1;

    @ConfigOption(path = "bounds.max", nullable = true)
    private Vector hubPos2;

    /** Landing point reached after entering a team-base portal. */
    @ConfigOption(path = "hub-portal-point", nullable = true)
    private ConfiguredLocation hubPortalPoint;

    public Location getHubPortalPoint() {
        return resolveLocation(hubPortalPoint);
    }

    public void setHubPortalPoint(Location value) {
        this.hubPortalPoint = captureLocation(value);
    }

    public static final List<String> BASE_POINTS =
            List.of(
                    "portal",
                    "normal-plot-1",
                    "normal-plot-2",
                    "normal-plot-3",
                    "normal-ref-1",
                    "normal-ref-2",
                    "normal-ref-3",
                    "golden-plot");
    public static final List<String> BASE_BUTTONS =
            List.of("normal-submit-1", "normal-submit-2", "normal-submit-3", "golden-submit");

    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    private Map<String, ConfiguredLocation> basePoints = Map.of();

    @Setter(lombok.AccessLevel.NONE)
    private List<BuildMartMaterialZone> materialZones = List.of();

    @Setter(lombok.AccessLevel.NONE)
    private Double jumpPadTargetY;

    private List<BlockBox> jumpPads = List.of();

    @Override
    protected void readSettings(MapSettings settings) {
        var points = new LinkedHashMap<String, ConfiguredLocation>();
        for (var keys : List.of(BASE_POINTS, BASE_BUTTONS))
            for (var key : keys) {
                var point = settings.point("base." + key);
                if (point != null) points.put(key, point);
            }
        basePoints = Map.copyOf(points);
        materialIslandCenters = readIslands(settings);
        materialZones = readZones(settings);

        var pads = new ArrayList<BlockBox>();
        List<MapSettings> rows = settings.has("jump-pads") ? settings.rows("jump-pads") : List.of();
        for (var row : rows) {
            var a = row.vector("pos1");
            var b = row.vector("pos2");
            if (a != null && b != null) pads.add(BlockBox.between(a, b));
        }
        jumpPads = List.copyOf(pads);
        jumpPadTargetY = rows.isEmpty() ? null : settings.number("jump-pad-target-y");
        if (jumpPadTargetY != null
                && pads.stream().anyMatch(pad -> jumpPadTargetY <= pad.max().getBlockY() + 1))
            settings.reject("jump-pad-target-y");
    }

    private static Map<BuildMartMaterialIsland, Vector> readIslands(MapSettings settings) {
        if (!settings.has("material-islands")) return Map.of();
        var centers = new EnumMap<BuildMartMaterialIsland, Vector>(BuildMartMaterialIsland.class);
        for (var row : settings.rows("material-islands")) {
            var island = BuildMartMaterialIsland.byId(row.text("id"));
            var center = row.vector("center");
            if (island == null) row.reject("id");
            else if (center != null) centers.put(island, center);
        }
        return Map.copyOf(centers);
    }

    private List<BuildMartMaterialZone> readZones(MapSettings settings) {
        if (!settings.has("material-zones")) return List.of();
        var zones = new ArrayList<BuildMartMaterialZone>();
        for (var row : settings.rows("material-zones")) {
            var id =
                    row.read(
                            "snapshot-id",
                            raw -> raw instanceof String text ? UUID.fromString(text) : null);
            var a = row.vector("pos1");
            var b = row.vector("pos2");
            if (id != null && a != null && b != null)
                zones.add(new BuildMartMaterialZone(id, a, b));
        }
        return List.copyOf(sortMaterialZones(zones));
    }

    public void setJumpPads(List<BlockBox> zones) {
        jumpPads = List.copyOf(zones);
    }

    /**
     * Persisted centres of the 24 physical material islands, keyed by their stable semantic
     * identity.
     */
    @Setter(lombok.AccessLevel.NONE)
    private Map<BuildMartMaterialIsland, Vector> materialIslandCenters = Map.of();

    /** Anchor where the current golden blueprint is pasted in the hub for players to observe. */
    @ConfigOption(path = "golden-display-point", nullable = true)
    private ConfiguredLocation goldenDisplayPoint;

    public Location getGoldenDisplayPoint() {
        return resolveLocation(goldenDisplayPoint);
    }

    public void setGoldenDisplayPoint(Location value) {
        this.goldenDisplayPoint = captureLocation(value);
    }

    /** How often (seconds) the golden blueprint is swapped; it stays live for this whole window. */
    @ConfigOption(path = "golden-refresh-seconds")
    private int goldenRefreshSeconds = 180;

    /** Cooldown (ms) on portal triggers to stop the player bouncing back and forth. */
    @ConfigOption(path = "portal-cooldown-millis")
    private long portalCooldownMillis = 1000L;

    public BuildMartBase getBaseTemplate() {
        return new BuildMartBase(key -> resolveRuntimeLocation(basePoints.get(key)));
    }

    /**
     * Geometry for the playable base assigned to {@code seat} (0-based). The editable template is
     * physical copy 0, so seat 0 resolves to physical copy 1 and is never assigned the template
     * itself.
     */
    @Nullable
    public BuildMartBase getSeatBase(int seat) {
        return resolveMapGeometry().baseForSeat(seat);
    }

    public @NotNull BuildMartMapGeometry resolveMapGeometry() {
        return BuildMartMapGeometry.from(this);
    }

    /** True when {@code location} lies within the configured hub bounding box. */
    public boolean isInHub(@NotNull Location location) {
        return resolveMapGeometry().isInHub(location);
    }

    /** Keeps the mostly vertical trajectory and its small forward displacement inside the arena. */
    public boolean isInJumpPadFlightPath(@NotNull Location location) {
        if (jumpPads.isEmpty()
                || jumpPadTargetY == null
                || location.getWorld() == null
                || !location.getWorld().getName().equals(runtimeWorldName())) return false;
        for (BlockBox zone : jumpPads) {
            Vector min = zone.min();
            Vector max = zone.max();
            if (location.getX() >= min.getX() - BuildMartJumpPads.FLIGHT_MARGIN
                    && location.getX() <= max.getX() + 1.0 + BuildMartJumpPads.FLIGHT_MARGIN
                    && location.getZ() >= min.getZ() - BuildMartJumpPads.FLIGHT_MARGIN
                    && location.getZ() <= max.getZ() + 1.0 + BuildMartJumpPads.FLIGHT_MARGIN
                    && location.getY() >= min.getY()
                    && location.getY() <= jumpPadTargetY + 1.0) return true;
        }
        return false;
    }

    /** True when a location is inside the stamped base cuboid for a particular seat. */
    public boolean isInBase(@NotNull Location location, int seat) {
        if (location.getWorld() == null
                || !location.getWorld().getName().equals(runtimeWorldName())) return false;
        Vector size = baseSchematicSize;
        if (size == null || seat < 0 || seat >= Math.max(0, baseCount)) return false;
        Vector origin = getBaseGrid().origin(playableCopyIndex(seat));
        return insideCuboid(location, origin, size);
    }

    /** True when a location is inside the physical 0th template cuboid. */
    public boolean isInBaseTemplate(@NotNull Location location) {
        if (location.getWorld() == null
                || !location.getWorld().getName().equals(runtimeWorldName())) return false;
        if (baseSchematicSize == null) return false;
        return insideCuboid(location, getBaseGrid().origin(0), baseSchematicSize);
    }

    private static boolean insideCuboid(
            @NotNull Location location, @NotNull Vector origin, @NotNull Vector size) {
        return location.getX() >= origin.getX()
                && location.getX() < origin.getX() + Math.max(1, size.getX())
                && location.getY() >= origin.getY()
                && location.getY() < origin.getY() + Math.max(1, size.getY())
                && location.getZ() >= origin.getZ()
                && location.getZ() < origin.getZ() + Math.max(1, size.getZ());
    }

    /**
     * Writes a structured location into the {@code base.<key>} template section and persists it.
     * Used by the area set-up commands; the admin configures these standing in seat 0's prepared
     * base.
     */
    public void setBaseLocation(String key, @NotNull Location location) {
        if (configuration == null) return;
        writeCoordinate(configuration, "base." + key, location);
        try {
            saveRuntimeConfiguration();
        } catch (Exception exception) {
            plugin.getLogger()
                    .warning(
                            LogText.formatGameLog(
                                    GameTypeEnum.BuildMart,
                                    areaName,
                                    MessageConfig.logText("logs.games.BuildMart.base.config-tag"),
                                    MessageConfig.logText("logs.games.BuildMart.base.save-tag"),
                                    MessageConfig.logText(
                                            "logs.games.BuildMart.base.save-failed",
                                            exception.getMessage())));
        }
    }

    public boolean hasBaseLocation(@NotNull String key) {
        return basePoints.containsKey(key);
    }

    /**
     * Physical grid index for a playable team seat; index 0 is reserved for the editable template.
     */
    public static int playableCopyIndex(int seat) {
        return seat + 1;
    }

    /** Map-specific centres inferred from the physical resource-island layout. */
    public @NotNull Map<BuildMartMaterialIsland, Vector> getMaterialIslandCenters() {
        Map<BuildMartMaterialIsland, Vector> copy = new EnumMap<>(BuildMartMaterialIsland.class);
        materialIslandCenters.forEach((island, center) -> copy.put(island, center.clone()));
        return Map.copyOf(copy);
    }

    /**
     * Assigns a zone by horizontal proximity; height only describes the stored centre, not
     * classification.
     */
    public @Nullable BuildMartMaterialIsland classifyMaterialZone(
            @NotNull BuildMartMaterialZone zone) {
        return classifyMaterialZone(zone, getMaterialIslandCenters());
    }

    private static @Nullable BuildMartMaterialIsland classifyMaterialZone(
            @NotNull BuildMartMaterialZone zone,
            @NotNull Map<BuildMartMaterialIsland, Vector> centers) {
        BuildMartMaterialIsland nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        double x = (zone.minX() + zone.maxX()) / 2.0;
        double z = (zone.minZ() + zone.maxZ()) / 2.0;
        for (BuildMartMaterialIsland island : BuildMartMaterialIsland.values()) {
            Vector center = centers.get(island);
            if (center == null) continue;
            double dx = x - center.getX();
            double dz = z - center.getZ();
            double distance = dx * dx + dz * dz;
            if (distance < nearestDistance) {
                nearest = island;
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    public @NotNull List<BuildMartMaterialZone> getMaterialZones(
            @NotNull BuildMartMaterialIsland island) {
        return getMaterialZonesByIsland().getOrDefault(island, List.of());
    }

    public @NotNull Map<BuildMartMaterialIsland, List<BuildMartMaterialZone>>
            getMaterialZonesByIsland() {
        Map<BuildMartMaterialIsland, Vector> centers = getMaterialIslandCenters();
        Map<BuildMartMaterialIsland, List<BuildMartMaterialZone>> grouped =
                new EnumMap<>(BuildMartMaterialIsland.class);
        for (BuildMartMaterialIsland island : BuildMartMaterialIsland.values()) {
            grouped.put(island, new ArrayList<>());
        }
        for (BuildMartMaterialZone zone : getMaterialZones()) {
            BuildMartMaterialIsland island = classifyMaterialZone(zone, centers);
            if (island != null) grouped.get(island).add(zone);
        }
        grouped.replaceAll((island, zones) -> List.copyOf(zones));
        return Map.copyOf(grouped);
    }

    private @NotNull List<BuildMartMaterialZone> sortMaterialZones(
            @NotNull List<BuildMartMaterialZone> source) {
        List<BuildMartMaterialZone> sorted = new ArrayList<>(source);
        Map<BuildMartMaterialIsland, Vector> centers = getMaterialIslandCenters();
        sorted.sort(
                Comparator.comparingInt(
                                (BuildMartMaterialZone zone) -> {
                                    BuildMartMaterialIsland island =
                                            classifyMaterialZone(zone, centers);
                                    return island == null ? Integer.MAX_VALUE : island.ordinal();
                                })
                        .thenComparing(
                                Comparator.comparingInt(BuildMartMaterialZone::minY).reversed())
                        .thenComparingInt(BuildMartMaterialZone::minZ)
                        .thenComparingInt(BuildMartMaterialZone::minX)
                        .thenComparing(zone -> zone.snapshotId().toString()));
        return sorted;
    }

    public boolean addMaterialZone(@NotNull BuildMartMaterialZone zone) {
        List<BuildMartMaterialZone> zones = new ArrayList<>(getMaterialZones());
        zones.add(zone);
        return setMaterialZones(zones);
    }

    public boolean clearMaterialZones() {
        return setMaterialZones(List.of());
    }

    public boolean setMaterialZones(@NotNull List<BuildMartMaterialZone> zones) {
        if (configuration == null) return false;
        List<Map<String, Object>> rows = new ArrayList<>();
        for (BuildMartMaterialZone zone : sortMaterialZones(zones)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("snapshot-id", zone.snapshotId().toString());
            row.put("pos1", VectorConfig.toMap(zone.pos1()));
            row.put("pos2", VectorConfig.toMap(zone.pos2()));
            rows.add(row);
        }
        Object previous = configuration.get("material-zones");
        configuration.set("material-zones", rows);
        try {
            saveRuntimeConfiguration();
            if (!BuildMartMaterialManifest.write(plugin, this)) {
                configuration.set("material-zones", previous);
                saveRuntimeConfiguration();
                plugin.getLogger()
                        .warning(
                                LogText.formatGameLog(
                                        GameTypeEnum.BuildMart,
                                        areaName,
                                        MessageConfig.logText(
                                                "logs.games.BuildMart.material-zones.tag"),
                                        MessageConfig.logText("logs.games.BuildMart.base.save-tag"),
                                        MessageConfig.logText(
                                                "logs.games.BuildMart.material-zones.manifest-rollback")));
                return false;
            }
            return true;
        } catch (Exception exception) {
            configuration.set("material-zones", previous);
            try {
                saveRuntimeConfiguration();
            } catch (Exception rollbackException) {
                plugin.getLogger()
                        .warning(
                                LogText.formatGameLog(
                                        GameTypeEnum.BuildMart,
                                        areaName,
                                        MessageConfig.logText(
                                                "logs.games.BuildMart.material-zones.tag"),
                                        MessageConfig.logText(
                                                "logs.games.BuildMart.material-zones.rollback-tag"),
                                        MessageConfig.logText(
                                                "logs.games.BuildMart.material-zones.rollback-failed",
                                                rollbackException.getMessage())));
            }
            plugin.getLogger()
                    .warning(
                            LogText.formatGameLog(
                                    GameTypeEnum.BuildMart,
                                    areaName,
                                    MessageConfig.logText("logs.games.BuildMart.base.config-tag"),
                                    MessageConfig.logText("logs.games.BuildMart.base.save-tag"),
                                    MessageConfig.logText(
                                            "logs.games.BuildMart.material-zones.save-failed",
                                            exception.getMessage())));
            return false;
        }
    }

    /** Generated inspection artifact; it is deliberately not read by gameplay or map loading. */
    public @NotNull File getMaterialManifestFile() {
        return new File(mapAssetsDir(), "material-manifest.yml");
    }

    public @NotNull File getBaseSchematicFile() {
        return new File(mapSchematicsDir(), "base.schem");
    }

    public @NotNull File getMaterialZoneSnapshotFile(@NotNull BuildMartMaterialZone zone) {
        return new File(materialZoneSnapshotDirectory(), zone.snapshotId() + ".schem");
    }

    public void deleteMaterialZoneSnapshot(@NotNull BuildMartMaterialZone zone) {
        File snapshot = getMaterialZoneSnapshotFile(zone);
        if (snapshot.isFile() && !snapshot.delete()) {
            plugin.getLogger()
                    .warning(
                            LogText.formatGameLog(
                                    GameTypeEnum.BuildMart,
                                    areaName,
                                    MessageConfig.logText(
                                            "logs.games.BuildMart.material-zones.tag"),
                                    MessageConfig.logText(
                                            "logs.games.BuildMart.material-zones.delete-tag"),
                                    MessageConfig.logText(
                                            "logs.games.BuildMart.material-zones.snapshot-delete-failed",
                                            snapshot.getName())));
        }
    }

    public @NotNull File materialZoneSnapshotDirectory() {
        return new File(mapSchematicsDir(), "material-zones");
    }

    @Override
    protected void saveCustomOptions() {
        if (configuration == null) return;
        List<Map<String, Object>> rows = new ArrayList<>();
        for (BlockBox zone : jumpPads) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("pos1", VectorConfig.toMap(zone.min()));
            row.put("pos2", VectorConfig.toMap(zone.max()));
            rows.add(row);
        }
        configuration.set("jump-pads", rows);

        configuration.set("material-islands", materialIslandRows(materialIslandCenters));
    }

    private static @NotNull List<Map<String, Object>> materialIslandRows(
            @NotNull Map<BuildMartMaterialIsland, Vector> centers) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (BuildMartMaterialIsland island : BuildMartMaterialIsland.values()) {
            Vector center = centers.get(island);
            if (center == null) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", island.id());
            row.put("center", VectorConfig.toMap(center));
            rows.add(row);
        }
        return rows;
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return GameSpawnResolver.first(
                this.getSpectatorSpawnPoint(),
                resolveRuntimeLocation(basePoints.get("portal")),
                this.getHubPortalPoint());
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        return FormalCapacity.teams(baseCount, "replication.count");
    }
}
