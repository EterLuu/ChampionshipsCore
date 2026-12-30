package ink.ziip.championshipscore.games.iamnotarobot.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.CourseReader;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.Vector;

@Getter
public final class RobotConfig extends BaseGameConfig {
    private static final int MAX_SECONDS = 15 * 60;
    private final String folderName = "games/iamnotarobot/";
    private final String resourceName = "iamnotarobot/map.yml";

    @Setter
    @ConfigOption(path = "replication.count", nullable = true)
    private int lanes;

    public RobotConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.IAmNotARobot;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    private VerificationCourse course;

    @Override
    protected void readSettings(MapSettings settings) {
        settings.integer("replication.count", 1, VerificationCourse.MAX_LANES);
        if (settings.has("prepare.pending-lanes"))
            settings.integer("prepare.pending-lanes", 1, VerificationCourse.MAX_LANES);
        if (settings.has("timer")) settings.integer("timer", 1, MAX_SECONDS);
        else if (getTimer() < 1 || getTimer() > MAX_SECONDS) settings.reject("timer");
        course = CourseReader.read(settings);
    }

    public ArenaGrid grid() {
        return lane -> resolveRuntimeVector(course.grid().origin(lane));
    }

    public Vector laneDelta(int lane) {
        return resolveRuntimeVector(course.grid().delta(lane));
    }

    public BlockBox laneBounds(int lane) {
        return course.bounds().translated(laneDelta(lane));
    }

    @Override
    public Vector getAreaPos1() {
        return course == null
                ? null
                : Vector.getMinimum(laneBounds(0).min(), laneBounds(lanes - 1).min());
    }

    @Override
    public Vector getAreaPos2() {
        return course == null
                ? null
                : Vector.getMaximum(laneBounds(0).max(), laneBounds(lanes - 1).max());
    }

    @Override
    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public Location laneView(int lane, World world) {
        return spectatorSpawnPoint
                .toVector()
                .add(laneDelta(lane))
                .toLocation(world, spectatorSpawnPoint.yaw(), spectatorSpawnPoint.pitch());
    }

    @Override
    public boolean isPrepareReady() {
        return super.isPrepareReady() && isLaneLayoutReady() && course != null;
    }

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

    public void recordLaneLayout(int count) {
        lanes = count;
        pendingLanes = null;
    }

    @Override
    public boolean markPreparePublished() {
        return pendingLanes == null && super.markPreparePublished();
    }

    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public void setSpectatorSpawnPoint(Location value) {
        spectatorSpawnPoint = captureLocation(value);
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int selected = Math.min(lanes, selectedArenas);
        return new FormalCapacity(
                selected,
                GameTypeEnum.ROBOT_TRACKS,
                selected * GameTypeEnum.ROBOT_TRACKS,
                "replication.count");
    }
}
