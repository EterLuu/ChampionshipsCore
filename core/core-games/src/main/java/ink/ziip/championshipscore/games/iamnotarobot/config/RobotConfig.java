package ink.ziip.championshipscore.games.iamnotarobot.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.util.Vector;

@Getter
public final class RobotConfig extends BaseGameConfig {
    private final String folderName = "games/iamnotarobot/";
    private final String resourceName = "iamnotarobot/map.yml";

    @Setter
    @ConfigOption(path = "replication.count")
    private int lanes;

    public RobotConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    public static final int MAP_VERSION = 2;

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.IAmNotARobot;
    }

    @Override
    public int getLatestVersion() {
        return MAP_VERSION;
    }

    @Override
    public Vector getAreaPos1() {
        return VerificationCourse.VENUE_GRID.origin(0);
    }

    @Override
    public Vector getAreaPos2() {
        return VerificationCourse.VENUE_GRID
                .origin(Math.max(0, lanes - 1))
                .add(VerificationCourse.VENUE_SIZE)
                .subtract(new Vector(1, 1, 1));
    }

    @Override
    public Location getSpectatorSpawnPoint() {
        if (spectatorSpawnPoint != null) return resolveLocation(spectatorSpawnPoint);
        var world = runtimeWorldName().isBlank() ? null : Bukkit.getWorld(runtimeWorldName());
        return world == null
                ? null
                : VerificationCourse.GRID
                        .origin(0)
                        .add(new Vector(9.5, VerificationCourse.HEIGHT, 5.5))
                        .toLocation(world);
    }

    @Override
    public boolean isPrepareReady() {
        return super.isPrepareReady() && isLaneLayoutReady() && validSettings();
    }

    @ConfigOption(path = "prepare.master-initializing", nullable = true)
    private Boolean masterInitializing;

    /** Largest layout that may need clearing after an interrupted copy operation. */
    @ConfigOption(path = "prepare.pending-lanes", nullable = true)
    private Integer pendingLanes;

    public boolean isLaneLayoutReady() {
        return isPrepareWorldBuilt() && pendingLanes == null;
    }

    public int lanesToClear() {
        // During Studio edits lanes is the desired count. Only the pending extent has
        // actually been claimed, including any partially pasted copies.
        return pendingLanes == null ? lanes : pendingLanes;
    }

    public boolean beginLaneReplication(int extent) {
        pendingLanes = extent;
        return markPrepareDirty();
    }

    /** The stamp and preset installer persist this only after the physical layout validates. */
    public void recordLaneLayout(int count) {
        lanes = count;
        pendingLanes = null;
    }

    @Override
    public boolean markPreparePublished() {
        return pendingLanes == null && super.markPreparePublished();
    }

    @Override
    protected void configureDraft() {
        // Only the creation transaction can explicitly arm a new venue. Missing history is unsafe.
        masterInitializing = false;
    }

    /**
     * Persist the claim before the first block changes. An interrupted stamp must not be mistaken
     * for a fresh draft after a restart, even if no floors have been built yet.
     */
    public boolean beginMasterInitialization() {
        if (isPrepareWorldBuilt()
                || !Boolean.FALSE.equals(masterInitializing)
                || !Boolean.FALSE.equals(configuration.get("prepare.world-built"))
                || !Boolean.FALSE.equals(configuration.get("prepare.published"))
                || !Boolean.TRUE.equals(configuration.get("prepare.dirty"))
                || !Integer.valueOf(0).equals(configuration.get("prepare.revision"))
                || getPreparePublishedAt() != null) return false;
        masterInitializing = true;
        if (markPrepareDirty()) return true;
        masterInitializing = false;
        return false;
    }

    public boolean completeMasterInitialization() {
        if (!Boolean.TRUE.equals(masterInitializing)) return false;
        masterInitializing = null;
        lanes = 1;
        pendingLanes = 1;
        return markPrepareWorldBuilt();
    }

    public static final int MAX_SECONDS = 15 * 60;

    public boolean validSettings() {
        return lanes >= 1
                && lanes <= VerificationCourse.MAX_LANES
                && getTimer() > 0
                && getTimer() <= MAX_SECONDS;
    }

    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public void setSpectatorSpawnPoint(Location value) {
        spectatorSpawnPoint = captureLocation(value);
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        return new FormalCapacity(
                Math.min(lanes, selectedArenas),
                GameTypeEnum.ROBOT_TRACKS,
                Math.min(lanes, selectedArenas) * GameTypeEnum.ROBOT_TRACKS,
                "replication.count");
    }
}
