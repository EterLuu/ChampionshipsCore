package ink.ziip.championshipscore.games.sulfursoccer.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.games.sulfursoccer.geometry.SulfurSoccerGeometry;
import ink.ziip.championshipscore.games.sulfursoccer.geometry.SulfurSoccerPenaltyLayout;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

@Getter
@Setter
public final class SulfurSoccerConfig extends BaseGameConfig {
    private final String resourceName = "sulfursoccer/map.yml";
    private final String folderName = "games/sulfursoccer/";

    @ConfigOption(path = "bounds.min", nullable = true)
    private Vector areaPos1;

    @ConfigOption(path = "bounds.max", nullable = true)
    private Vector areaPos2;

    @ConfigOption(path = "right-area-pos1", nullable = true)
    private Vector rightAreaPos1;

    @ConfigOption(path = "right-area-pos2", nullable = true)
    private Vector rightAreaPos2;

    @ConfigOption(path = "left-area-pos1", nullable = true)
    private Vector leftAreaPos1;

    @ConfigOption(path = "left-area-pos2", nullable = true)
    private Vector leftAreaPos2;

    @ConfigOption(path = "right-goal-pos1", nullable = true)
    private Vector rightGoalPos1;

    @ConfigOption(path = "right-goal-pos2", nullable = true)
    private Vector rightGoalPos2;

    @ConfigOption(path = "left-goal-pos1", nullable = true)
    private Vector leftGoalPos1;

    @ConfigOption(path = "left-goal-pos2", nullable = true)
    private Vector leftGoalPos2;

    @ConfigOption(path = "right-spawn-points")
    private List<ConfiguredLocation> rightSpawnPoints = new ArrayList<>();

    @ConfigOption(path = "left-spawn-points")
    private List<ConfiguredLocation> leftSpawnPoints = new ArrayList<>();

    @ConfigOption(path = "right-team-color-blocks")
    private List<Vector> rightTeamColorBlocks = new ArrayList<>();

    @ConfigOption(path = "left-team-color-blocks")
    private List<Vector> leftTeamColorBlocks = new ArrayList<>();

    @ConfigOption(path = "ball-spawn-point", nullable = true)
    private ConfiguredLocation ballSpawnPoint;

    public Location getBallSpawnPoint() {
        return resolveLocation(ballSpawnPoint);
    }

    public void setBallSpawnPoint(Location value) {
        this.ballSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "goals-to-win", nullable = true)
    private Integer goalsToWin;

    public int getGoalsToWin() {
        return goalsToWin == null ? games().sulfurSoccer().rules().defaultGoalsToWin() : goalsToWin;
    }

    @ConfigOption(path = "kickoff-countdown")
    private int kickoffCountdown = 5;

    public SulfurSoccerConfig(RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.SulfurSoccer;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    public static Vector parseColorBlock(Object raw) {
        Vector point = raw instanceof Vector vector ? vector.clone() : VectorConfig.read(raw);
        if (point == null
                || point.getX() != point.getBlockX()
                || point.getY() != point.getBlockY()
                || point.getZ() != point.getBlockZ()
                || point.getX() < -30_000_000
                || point.getX() >= 30_000_000
                || point.getZ() < -30_000_000
                || point.getZ() >= 30_000_000
                || point.getY() < -64
                || point.getY() >= 320)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.SulfurSoccer.validation.invalid-color-coordinate"));
        return point;
    }

    public Location bind(Location location) {
        if (location == null) return null;
        Location result = location.clone();
        result.setWorld(Bukkit.getWorld(runtimeWorldName()));
        return result;
    }

    /**
     * Parse without requiring a loaded Bukkit world, so publication can validate every coordinate.
     */
    public Location parseSpawn(Object raw) {
        ConfiguredLocation point =
                raw instanceof ConfiguredLocation typed ? typed : ConfiguredLocation.read(raw);
        if (point == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.SulfurSoccer.validation.missing-spawn"));
        return point.acceptWorld(runtimeWorldName()).resolve(identifier -> null);
    }

    public void validate() {
        if (getGoalsToWin() < 1 || kickoffCountdown < 1 || kickoffCountdown > 60)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.SulfurSoccer.validation.invalid-match-settings"));
        BoundingBox field = SulfurSoccerGeometry.box(areaPos1, areaPos2);
        BoundingBox right = SulfurSoccerGeometry.box(rightAreaPos1, rightAreaPos2);
        BoundingBox left = SulfurSoccerGeometry.box(leftAreaPos1, leftAreaPos2);
        BoundingBox rightGoal = SulfurSoccerGeometry.box(rightGoalPos1, rightGoalPos2);
        BoundingBox leftGoal = SulfurSoccerGeometry.box(leftGoalPos1, leftGoalPos2);
        if (!field.contains(right) || !field.contains(left) || right.overlaps(left))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.SulfurSoccer.validation.invalid-halves"));
        if (!right.contains(rightGoal) || !left.contains(leftGoal))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.SulfurSoccer.validation.invalid-goals"));
        validateSpawns(
                rightSpawnPoints,
                right,
                rightGoal,
                MessageConfig.codeText("studio.games.SulfurSoccer.validation.right-team"));
        validateSpawns(
                leftSpawnPoints,
                left,
                leftGoal,
                MessageConfig.codeText("studio.games.SulfurSoccer.validation.left-team"));
        if (ballSpawnPoint == null
                || !SulfurSoccerGeometry.finite(ballSpawnPoint.toVector())
                || !field.contains(ballSpawnPoint.toVector())
                || rightGoal.contains(ballSpawnPoint.toVector())
                || leftGoal.contains(ballSpawnPoint.toVector()))
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.SulfurSoccer.validation.invalid-ball-spawn"));
        if (spectatorSpawnPoint == null
                || !SulfurSoccerGeometry.finite(spectatorSpawnPoint.toVector())
                || field.contains(spectatorSpawnPoint.toVector()))
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.SulfurSoccer.validation.unsafe-spectator"));
        double floorY = Math.floor(parseSpawn(rightSpawnPoints.getFirst()).getY() - 0.01) + 1;
        SulfurSoccerPenaltyLayout.resolve(field, rightGoal, leftGoal, floorY);
        SulfurSoccerPenaltyLayout.resolve(field, leftGoal, rightGoal, floorY);
        HashSet<Vector> colorBlocks = new HashSet<>();
        BoundingBox protectedPitch = field.clone().expand(0, 1, 0, 0, 0, 0);
        validateColorBlocks(rightTeamColorBlocks, colorBlocks, protectedPitch);
        validateColorBlocks(leftTeamColorBlocks, colorBlocks, protectedPitch);
    }

    private static void validateColorBlocks(
            List<Vector> blocks, HashSet<Vector> unique, BoundingBox pitch) {
        if (blocks == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.SulfurSoccer.validation.missing-color-blocks"));
        for (var raw : blocks) {
            Vector point = parseColorBlock(raw);
            if (!unique.add(point) || pitch.contains(point))
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "studio.games.SulfurSoccer.validation.conflicting-color-blocks"));
        }
    }

    private void validateSpawns(
            List<ConfiguredLocation> spawns, BoundingBox half, BoundingBox goal, String name) {
        if (spawns == null || spawns.size() != 4)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.SulfurSoccer.validation.wrong-spawn-count", name));
        HashSet<Vector> unique = new HashSet<>();
        for (var raw : spawns) {
            Vector point = parseSpawn(raw).toVector();
            if (!half.contains(point) || goal.contains(point) || !unique.add(point))
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "studio.games.SulfurSoccer.validation.invalid-spawn-positions",
                                name));
        }
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return GameSpawnResolver.firstPoint(
                this, this.getRightSpawnPoints(), this.getLeftSpawnPoints());
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int left = FormalCapacity.distinct(leftSpawnPoints),
                right = FormalCapacity.distinct(rightSpawnPoints);
        return FormalCapacity.sides(
                1,
                Math.min(left, right),
                left <= right ? "left-spawn-points" : "right-spawn-points");
    }
}
