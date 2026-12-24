package ink.ziip.championshipscore.games.riptiderush.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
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
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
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

    @ConfigOption(path = "finish-point", nullable = true)
    private ConfiguredLocation finishPoint;

    public Location getFinishPoint() {
        return resolveLocation(finishPoint);
    }

    public void setFinishPoint(Location value) {
        this.finishPoint = captureLocation(value);
    }

    @ConfigOption(path = "course.finish-platform.building")
    private String finishPlatformBuilding = "";

    @ConfigOption(path = "course.finish-platform.background")
    private String finishPlatformBackground = "";

    private String resolvedFinishBuilding;
    private String resolvedFinishBackground;
    private RiptideFinishPlatform resolvedFinishPlatform;

    public RiptideFinishPlatform resolveFinishPlatform() {
        if (finishPlatformBuilding.isEmpty() && finishPlatformBackground.isEmpty()) return null;
        if (!finishPlatformBuilding.equals(resolvedFinishBuilding)
                || !finishPlatformBackground.equals(resolvedFinishBackground)) {
            var platform =
                    new RiptideFinishPlatform(finishPlatformBuilding, finishPlatformBackground);
            resolvedFinishPlatform = platform;
            resolvedFinishBuilding = finishPlatformBuilding;
            resolvedFinishBackground = finishPlatformBackground;
        }
        return resolvedFinishPlatform;
    }

    @ConfigOption(path = "course.layout.adaptive")
    private boolean adaptiveLayout;

    @ConfigOption(path = "course.layout.minimum-length")
    private int minimumCourseLength = 500;

    @ConfigOption(path = "course.layout.maximum-length")
    private int maximumCourseLength = 650;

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

    @ConfigOption(path = "course.pool")
    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    private List<Map<String, Object>> pool = defaultPool();

    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    private List<Map<String, Object>> resolvedPoolSource;

    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    private List<RiptideLevelTemplate> resolvedPool;

    public static List<Map<String, Object>> defaultPool() {
        var rows = new java.util.ArrayList<Map<String, Object>>();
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
                                        1)
                                .serialize());
            }
        }
        rows.addAll(
                RiptideHitwCatalog.templates().stream()
                        .map(RiptideLevelTemplate::serialize)
                        .toList());
        return List.copyOf(rows);
    }

    /** Use the same local course anchors for drafts, publication and runtime views. */
    public static void automaticLayout(YamlConfiguration yaml) {
        LocationConfig.writeCoordinates(
                yaml, "start-point", new ConfiguredLocation(null, .5, 80, -110.5, 0, 0));
        LocationConfig.writeCoordinates(
                yaml, "finish-point", new ConfiguredLocation(null, .5, 80, 389.5, 0, 0));
    }

    @Override
    public void loadFromConfiguration(@NotNull YamlConfiguration yaml) {
        automaticLayout(yaml);
        super.loadFromConfiguration(yaml);
        resolvePool();
    }

    /**
     * Checked persistence: do not acknowledge a saved building if the map file could not be
     * written.
     */
    public void saveBuilding(RiptideLevelTemplate replacement) throws java.io.IOException {
        var oldPool = pool;
        var oldDirty = prepareDirty;
        var rows = new java.util.ArrayList<>(resolvePool());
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
        configuration.set("course.pool", pool);
        configuration.set("prepare.dirty", true);
        java.nio.file.Path pending = null;
        try {
            pending =
                    java.nio.file.Files.createTempFile(
                            configurationPath.getParent(), "riptide-building-", ".tmp");
            configuration.save(pending.toFile());
            try {
                java.nio.file.Files.move(
                        pending,
                        configurationPath,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                java.nio.file.Files.move(
                        pending,
                        configurationPath,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (java.io.IOException error) {
            pool = oldPool;
            prepareDirty = oldDirty;
            configuration.set("course.pool", oldPool);
            configuration.set("prepare.dirty", oldDirty);
            throw error;
        } finally {
            if (pending != null) java.nio.file.Files.deleteIfExists(pending);
        }
    }

    public List<RiptideLevelTemplate> resolvePool() {
        // YAML loading and rollback replace the raw field through reflection. Identity, rather
        // than a dirty flag, also catches those replacements. Owned rows are deeply immutable.
        if (pool == resolvedPoolSource && resolvedPool != null) return resolvedPool;
        if (pool == null || pool.size() > MAX_POOL_SIZE)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-pool.capacity-exceeded"));
        List<RiptideLevelTemplate> resolved =
                pool.stream().map(RiptideLevelTemplate::parse).toList();
        setTemplates(resolved);
        return resolvedPool;
    }

    public List<Map<String, Object>> getPool() {
        resolvePool();
        return pool;
    }

    public void setPool(List<Map<String, Object>> rows) {
        if (rows == null || rows.size() > MAX_POOL_SIZE)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-pool.capacity-exceeded"));
        setTemplates(rows.stream().map(RiptideLevelTemplate::parse).toList());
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
        // serialize() owns the row, while blueprint.serialize() and floor are already immutable.
        pool =
                resolved.stream()
                        .map(t -> java.util.Collections.unmodifiableMap(t.serialize()))
                        .toList();
        resolvedPoolSource = pool;
        resolvedPool = resolved;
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
        validateLayout();
        if (startPoint == null || finishPoint == null)
            throw new IllegalArgumentException("start and finish are required");
        var start = getStartPoint();
        var finish = getFinishPoint();
        var geometry = RiptideCourseGeometry.resolve(start, finish, raftWidth, raftLength);
        return adaptiveLayout ? geometry.withLength(minimumCourseLength) : geometry;
    }

    public void validateLayout() {
        if (!adaptiveLayout) return;
        if (minimumCourseLength < 16
                || maximumCourseLength < minimumCourseLength
                || maximumCourseLength > 4096
                || !Double.isFinite(transitionSeconds)
                || transitionSeconds < 0
                || transitionSeconds > 10
                || clearanceBlocks < 2
                || clearanceBlocks > 64
                || timeReserveSeconds < 0
                || timeReserveSeconds >= getTimer())
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.course.invalid-layout"));
    }

    /** The entire reserved corridor must remain inside the map's owned area. */
    public RiptideCourseGeometry resolveGenerationGeometry() {
        validateLayout();
        var geometry = resolveGeometry();
        var reserved = adaptiveLayout ? geometry.withLength(maximumCourseLength) : geometry;
        var platform = resolveFinishPlatform();
        if (platform != null)
            platform.validate(geometry.totalSteps(), reserved.totalSteps(), geometry.halfLength());
        return reserved;
    }

    public RiptideCourseGeometry resolveGeometry(RiptideCoursePlan plan) {
        var reserved = resolveGenerationGeometry();
        if (plan.totalSteps() > reserved.totalSteps())
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.course.plan-outside-reserve"));
        return reserved.withLength(plan.totalSteps());
    }

    @Override
    public @Nullable Vector getAreaPos1() {
        try {
            var geometry = resolveGenerationGeometry();
            var minimum = geometry.areaMinimum(Math.max(2, obstacleMargin), 12);
            var platform = resolveFinishPlatform();
            return platform == null
                    ? minimum
                    : Vector.getMinimum(minimum, platform.backgroundBounds().minimum(geometry));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @Override
    public @Nullable Vector getAreaPos2() {
        try {
            var geometry = resolveGenerationGeometry();
            var maximum =
                    geometry.areaMaximum(
                            Math.max(2, obstacleMargin), Math.max(12, clearHeight + 3));
            var platform = resolveFinishPlatform();
            return platform == null
                    ? maximum
                    : Vector.getMaximum(maximum, platform.backgroundBounds().maximum(geometry));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @Override
    public @Nullable Location getSpectatorSpawnPoint() {
        if (spectatorSpawnPoint != null) return resolveLocation(spectatorSpawnPoint);
        try {
            RiptideCourseGeometry geometry = resolveGeometry();
            Location location = geometry.centerAt(geometry.totalSteps() / 2).add(0D, 10D, 0D);
            float yaw =
                    geometry.stepX() > 0
                            ? -90F
                            : geometry.stepX() < 0 ? 90F : geometry.stepZ() > 0 ? 0F : 180F;
            location.setYaw(yaw);
            location.setPitch(35F);
            return location;
        } catch (RuntimeException ignored) {
            return startPoint == null ? null : getStartPoint().add(0D, 8D, 0D);
        }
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
        if (startPoint == null || finishPoint == null)
            return FormalCapacity.players(0, "start-point/finish-point");
        try {
            var deck =
                    RiptideCourseGeometry.resolve(
                            startPoint.resolve(w -> null),
                            finishPoint.resolve(w -> null),
                            raftWidth,
                            raftLength);
            return FormalCapacity.players(
                    deck.spawnCapacity(), "generation.raft-width/raft-length");
        } catch (IllegalArgumentException invalid) {
            return FormalCapacity.players(0, "generation.raft-width/raft-length or course anchors");
        }
    }
}
