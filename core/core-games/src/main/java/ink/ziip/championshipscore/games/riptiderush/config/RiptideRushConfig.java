package ink.ziip.championshipscore.games.riptiderush.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGeometry;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCoursePlan;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideDifficulty;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideFinishPlatform;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideHitwCatalog;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideLevelTemplate;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideLevelType;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideStoppedAllocation;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

@Getter
@Setter
public class RiptideRushConfig extends BaseGameConfig {
    public static final int MAX_POOL_SIZE = 512;
    private final String resourceName = "riptiderush/map.yml";
    private final String folderName = "games/riptiderush/";

    public RiptideRushConfig(RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.RiptideRush;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @ConfigOption(path = "start-point", nullable = true)
    private ConfiguredLocation startPoint;

    public Location getStartPoint() {
        return resolveLocation(startPoint);
    }

    public void setStartPoint(Location value) {
        this.startPoint = captureLocation(value);
    }

    @Setter(lombok.AccessLevel.NONE)
    private RiptideFinishPlatform finishPlatform;

    private Integer minimumCourseLength;
    private Integer maximumCourseLength;

    @ConfigOption(path = "course.layout.transition-seconds")
    private double transitionSeconds = 1.5;

    @ConfigOption(path = "course.layout.clearance-blocks")
    private int clearanceBlocks = 6;

    @ConfigOption(path = "course.layout.time-reserve-seconds")
    private int timeReserveSeconds = 10;

    @ConfigOption(path = "course.wall-groups")
    private boolean wallGroups = true;

    @ConfigOption(path = "course.counts.pass")
    private int passCount = 14;

    @ConfigOption(path = "course.counts.math")
    private int mathCount = 5;

    @ConfigOption(path = "course.counts.stopped")
    private int stoppedCount = 8;

    @ConfigOption(path = "course.counts.rhythm")
    private int rhythmCount = 5;

    @ConfigOption(path = "course.stopped-allocation.mode")
    private String stoppedAllocationMode = "WEIGHTED";

    @ConfigOption(path = "course.stopped-allocation.weights.color-floor")
    private int colorFloorWeight = 3;

    @ConfigOption(path = "course.stopped-allocation.weights.dodge")
    private int dodgeWeight = 3;

    @ConfigOption(path = "course.stopped-allocation.weights.side-sweep")
    private int sideSweepWeight = 2;

    public RiptideStoppedAllocation stoppedAllocation(long seed) {
        return RiptideStoppedAllocation.allocate(
                stoppedCount,
                stoppedAllocationMode,
                colorFloorWeight,
                dodgeWeight,
                sideSweepWeight,
                seed);
    }

    public RiptideStoppedAllocation previewStoppedAllocation() {
        return stoppedAllocation(previewSeed);
    }

    public int stoppedChildWeight(RiptideLevelType type) {
        return switch (type) {
            case COLOR_FLOOR -> colorFloorWeight;
            case DODGE -> dodgeWeight;
            default ->
                    throw new IllegalArgumentException(
                            MessageConfig.codeText(
                                    "studio.games.RiptideRush.stopped-challenge.unknown-subtype"));
        };
    }

    public void setStoppedChildWeight(RiptideLevelType type, int weight) {
        if (weight < 0 || weight > 100)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.stopped-challenge.invalid-weight"));
        switch (type) {
            case COLOR_FLOOR -> {
                RiptideStoppedAllocation.allocate(
                        stoppedCount,
                        stoppedAllocationMode,
                        weight,
                        dodgeWeight,
                        sideSweepWeight,
                        previewSeed);
                colorFloorWeight = weight;
            }
            case DODGE -> {
                RiptideStoppedAllocation.allocate(
                        stoppedCount,
                        stoppedAllocationMode,
                        colorFloorWeight,
                        weight,
                        sideSweepWeight,
                        previewSeed);
                dodgeWeight = weight;
            }
            default ->
                    throw new IllegalArgumentException(
                            MessageConfig.codeText(
                                    "studio.games.RiptideRush.stopped-challenge.unknown-subtype"));
        }
    }

    public void setSideSweepWeight(int weight) {
        if (weight < 0 || weight > 100)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.stopped-challenge.invalid-weight"));
        RiptideStoppedAllocation.allocate(
                stoppedCount,
                stoppedAllocationMode,
                colorFloorWeight,
                dodgeWeight,
                weight,
                previewSeed);
        sideSweepWeight = weight;
    }

    public void setStoppedAllocationMode(String mode) {
        RiptideStoppedAllocation.allocate(
                stoppedCount, mode, colorFloorWeight, dodgeWeight, sideSweepWeight, previewSeed);
        stoppedAllocationMode = mode.trim().toUpperCase(java.util.Locale.ROOT);
    }

    public void setStoppedCount(int stoppedCount) {
        RiptideStoppedAllocation.allocate(
                stoppedCount,
                stoppedAllocationMode,
                colorFloorWeight,
                dodgeWeight,
                sideSweepWeight,
                previewSeed);
        this.stoppedCount = stoppedCount;
    }

    @ConfigOption(path = "course.preview-seed")
    private long previewSeed = 1;

    @ConfigOption(path = "course.fixed-seed")
    private String fixedSeed = "";

    private List<RiptideLevelTemplate> templates = List.of();

    public static List<RiptideLevelTemplate> defaultPool() {
        var rows = new java.util.ArrayList<RiptideLevelTemplate>();
        for (var type : RiptideLevelType.values()) {
            for (var variant : RiptideLevelTemplate.variants(type)) {
                if (variant.equals("AUTO")) continue;
                rows.add(
                        new RiptideLevelTemplate(
                                type.name().toLowerCase(java.util.Locale.ROOT)
                                        + "_"
                                        + variant.toLowerCase(java.util.Locale.ROOT),
                                RiptideLevelTemplate.variantName(variant),
                                type,
                                variant,
                                true,
                                10,
                                64,
                                1));
            }
        }
        rows.addAll(RiptideHitwCatalog.templates());
        return List.copyOf(rows);
    }

    @Override
    protected void readSettings(MapSettings settings) {
        if (startPoint == null) settings.reject("start-point");
        else {
            if (!RiptideCourseGeometry.cardinalYaw(startPoint.yaw()))
                settings.reject("start-point.yaw");
            if (startPoint.pitch() != 0) settings.reject("start-point.pitch");
        }
        var layout = settings.section("course.layout");
        minimumCourseLength = layout.integer("minimum-length");
        maximumCourseLength = layout.integer("maximum-length");
        if (!RiptideCourseGeometry.validLength(minimumCourseLength))
            layout.reject("minimum-length");
        if (!RiptideCourseGeometry.validLength(maximumCourseLength)
                || minimumCourseLength != null && maximumCourseLength < minimumCourseLength)
            layout.reject("maximum-length");
        if (!Double.isFinite(transitionSeconds) || transitionSeconds < 0 || transitionSeconds > 10)
            layout.reject("transition-seconds");
        if (clearanceBlocks < 2 || clearanceBlocks > 64) layout.reject("clearance-blocks");
        if (timeReserveSeconds < 0 || timeReserveSeconds >= getTimer())
            layout.reject("time-reserve-seconds");
        if (!RiptideCourseGeometry.validDimension(raftWidth))
            settings.reject("generation.raft-width");
        if (!RiptideCourseGeometry.validDimension(raftLength))
            settings.reject("generation.raft-length");
        finishPlatform =
                RiptideFinishPlatform.read(
                        settings, minimumCourseLength, maximumCourseLength, raftLength / 2);
        templates = readPool(settings);
    }

    private static List<RiptideLevelTemplate> readPool(MapSettings settings) {
        if (!settings.has("course.pool")) return defaultPool();
        var rows = settings.rows("course.pool");
        if (rows.size() > MAX_POOL_SIZE) settings.reject("course.pool");
        var ids = new HashSet<String>();
        var result = new java.util.ArrayList<RiptideLevelTemplate>();
        for (var row : rows) {
            var template = row.read("", raw -> RiptideLevelTemplate.parse((Map<?, ?>) raw));
            if (template == null) continue;
            if (!ids.add(template.id())) row.reject("id");
            result.add(template);
        }
        return List.copyOf(result);
    }

    @Override
    protected void saveCustomOptions() {
        configuration.set(
                "course.pool", templates.stream().map(RiptideLevelTemplate::serialize).toList());
    }

    public void saveBuilding(RiptideLevelTemplate replacement) throws java.io.IOException {
        var previous = templates;
        var oldDirty = prepareDirty;
        var rows = new java.util.ArrayList<>(templates);
        int index = -1;
        for (int i = 0; i < rows.size(); i++)
            if (rows.get(i).id().equals(replacement.id())) index = i;
        if (index < 0)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.building.variant-missing"));
        rows.set(index, replacement);
        if (configuration == null || configurationPath == null)
            throw new java.io.IOException(
                    MessageConfig.codeText("studio.games.RiptideRush.building.map-not-loaded"));
        setTemplates(rows);
        recordPrepareEdit();
        var original = configuration.get("course.pool");
        saveCustomOptions();
        configuration.set("prepare.dirty", true);
        try {
            saveRuntimeConfiguration();
        } catch (java.io.IOException | RuntimeException error) {
            templates = previous;
            prepareDirty = oldDirty;
            configuration.set("course.pool", original);
            configuration.set("prepare.dirty", oldDirty);
            throw error;
        }
    }

    public void setTemplates(List<RiptideLevelTemplate> templates) {
        var resolved = List.copyOf(templates);
        if (resolved.size() > MAX_POOL_SIZE)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-pool.capacity-exceeded"));
        var ids = new HashSet<String>();
        for (var template : resolved)
            if (!ids.add(template.id()))
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "studio.games.RiptideRush.level-pool.duplicate-id", template.id()));
        this.templates = resolved;
    }

    public long nextCourseSeed() {
        return fixedSeed == null || fixedSeed.isBlank()
                ? java.util.concurrent.ThreadLocalRandom.current().nextLong()
                : Long.parseLong(fixedSeed.trim());
    }

    @ConfigOption(path = "generation.raft-width")
    private int raftWidth;

    @ConfigOption(path = "generation.raft-length")
    private int raftLength;

    @ConfigOption(path = "generation.obstacle-margin")
    private int obstacleMargin;

    @ConfigOption(path = "generation.clear-height")
    private int clearHeight;

    @ConfigOption(path = "generation.minimum-level-spacing")
    private int minimumLevelSpacing;

    @ConfigOption(path = "generation.raft-material")
    private String raftMaterial;

    @ConfigOption(path = "generation.obstacle-material")
    private String obstacleMaterial;

    @ConfigOption(path = "movement.base-speed")
    private double baseSpeed;

    @ConfigOption(path = "movement.final-speed")
    private double finalSpeed;

    public boolean hasValidMovementSpeeds() {
        // Leave headroom below ordinary ground sprinting (~5.6 blocks/s), even without Speed I.
        return Double.isFinite(baseSpeed)
                && Double.isFinite(finalSpeed)
                && baseSpeed >= .25D
                && finalSpeed >= baseSpeed
                && finalSpeed <= 5.5D;
    }

    public double speedAtProgress(double progress) {
        return RiptideDifficulty.speed(progress, baseSpeed, finalSpeed);
    }

    @ConfigOption(path = "movement.horizontal-padding")
    private double horizontalPadding;

    @ConfigOption(path = "movement.fall-distance")
    private double fallDistance;

    @ConfigOption(path = "movement.trail-material")
    private String trailMaterial;

    @ConfigOption(path = "math.preview-blocks")
    private int mathPreviewBlocks;

    // Addition/subtraction range; multiplication independently uses 10..99 and 2..9 in either
    // order.
    @ConfigOption(path = "math.minimum-operand")
    private int minimumOperand;

    @ConfigOption(path = "math.maximum-operand")
    private int maximumOperand;

    public RiptideCourseGeometry resolveGeometry() {
        return geometry(minimumCourseLength);
    }

    public RiptideCourseGeometry resolveGenerationGeometry() {
        return geometry(maximumCourseLength);
    }

    public RiptideCourseGeometry resolveGeometry(RiptideCoursePlan plan) {
        if (maximumCourseLength == null || plan.totalSteps() > maximumCourseLength)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.course.plan-outside-reserve"));
        return geometry(plan.totalSteps());
    }

    private RiptideCourseGeometry geometry(Integer length) {
        if (!hasGeometry(length)) throw new IllegalArgumentException(settingsError());
        return RiptideCourseGeometry.resolve(getStartPoint(), length, raftWidth, raftLength);
    }

    private boolean hasGeometry(Integer length) {
        return startPoint != null
                && RiptideCourseGeometry.cardinalYaw(startPoint.yaw())
                && startPoint.pitch() == 0
                && RiptideCourseGeometry.validDimension(raftWidth)
                && RiptideCourseGeometry.validDimension(raftLength)
                && RiptideCourseGeometry.validLength(length);
    }

    private @Nullable BlockBox reservedArea() {
        if (!hasGeometry(maximumCourseLength)) return null;
        var geometry = resolveGenerationGeometry();
        var course = geometry.area(Math.max(2, obstacleMargin), 12, Math.max(12, clearHeight + 3));
        if (finishPlatform == null) return course;
        var scenery = finishPlatform.backgroundBounds(geometry);
        return new BlockBox(
                Vector.getMinimum(course.min(), scenery.min()),
                Vector.getMaximum(course.max(), scenery.max()));
    }

    @Override
    public @Nullable Vector getAreaPos1() {
        var area = reservedArea();
        return area == null ? null : area.min();
    }

    @Override
    public @Nullable Vector getAreaPos2() {
        var area = reservedArea();
        return area == null ? null : area.max();
    }

    @Override
    public @Nullable Location getSpectatorSpawnPoint() {
        if (spectatorSpawnPoint != null) return resolveLocation(spectatorSpawnPoint);
        if (!hasGeometry(minimumCourseLength)) return null;
        Location location = resolveGeometry().centerAt(minimumCourseLength / 2).add(0D, 10D, 0D);
        location.setPitch(35F);
        return location;
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return this.getStartPoint();
    }

    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public void setSpectatorSpawnPoint(Location value) {
        spectatorSpawnPoint = captureLocation(value);
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        return FormalCapacity.players(
                RiptideCourseGeometry.spawnCapacity(raftWidth, raftLength),
                "generation.raft-width/raft-length");
    }
}
