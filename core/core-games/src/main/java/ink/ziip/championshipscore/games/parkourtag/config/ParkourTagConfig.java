package ink.ziip.championshipscore.games.parkourtag.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.games.parkourtag.geometry.ParkourTagLayout;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.List;

@Getter
@Setter
public class ParkourTagConfig extends BaseGameConfig {
    private final String resourceName = "parkourtag/map.yml";
    private final String folderName = "games/parkourtag/";

    public ParkourTagConfig(RuntimePlugin championshipsCore, String areaName) {
        super(championshipsCore, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.ParkourTag;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    /** Bound by the prepare flow before publication; blank in a new draft template. */

    /** Number of independently runnable instances stamped from copy 0 in this map. */
    @ConfigOption(path = "replication.count")
    private int copyCount = 8;

    @ConfigOption(path = "replication.origin", nullable = true)
    private Vector copyLayoutOrigin;

    @ConfigOption(path = "replication.step", nullable = true)
    private Vector copyLayoutStep;

    @ConfigOption(path = "replication.size", nullable = true)
    private Vector copySize;

    public @NotNull ArenaGrid getCopyGrid() {
        Vector origin = copyLayoutOrigin == null ? ParkourTagLayout.FIRST : copyLayoutOrigin;
        Vector step = copyLayoutStep == null ? ParkourTagLayout.STEP : copyLayoutStep;
        return new RowArenaGrid(origin, step);
    }

    public @NotNull ArenaGrid prepareCopyGrid(@NotNull Vector size) {
        copyLayoutOrigin =
                areaPos1 == null || areaPos2 == null
                        ? ParkourTagLayout.FIRST.clone()
                        : Vector.getMinimum(areaPos1, areaPos2);
        // A PKT copy is a complete two-track match unit. Keep the established 512-block pitch even
        // when the captured schematic itself is much narrower; adjacent match infrastructure
        // extends
        // beyond the tight clipboard footprint and must not be packed by the generic adaptive
        // planner.
        copyLayoutStep = ParkourTagLayout.STEP.clone();
        copySize = size.clone();
        return getCopyGrid();
    }

    @ConfigOption(path = "bounds.min")
    private Vector areaPos1;

    @ConfigOption(path = "bounds.max")
    private Vector areaPos2;

    @ConfigOption(path = "right-prepare-spot")
    private ConfiguredLocation rightPrepareSpot;

    public Location getRightPrepareSpot() {
        return resolveLocation(rightPrepareSpot);
    }

    public void setRightPrepareSpot(Location value) {
        this.rightPrepareSpot = captureLocation(value);
    }

    @ConfigOption(path = "left-prepare-spot")
    private ConfiguredLocation leftPrepareSpot;

    public Location getLeftPrepareSpot() {
        return resolveLocation(leftPrepareSpot);
    }

    public void setLeftPrepareSpot(Location value) {
        this.leftPrepareSpot = captureLocation(value);
    }

    /** Wall-mounted button used by slot A players to volunteer as their team's chaser. */
    @ConfigOption(path = "right-chaser-button")
    private ConfiguredLocation rightChaserButton;

    public Location getRightChaserButton() {
        return resolveLocation(rightChaserButton);
    }

    public void setRightChaserButton(Location value) {
        this.rightChaserButton = captureLocation(value);
    }

    /** Wall-mounted button used by slot B players to volunteer as their team's chaser. */
    @ConfigOption(path = "left-chaser-button")
    private ConfiguredLocation leftChaserButton;

    public Location getLeftChaserButton() {
        return resolveLocation(leftChaserButton);
    }

    public void setLeftChaserButton(Location value) {
        this.leftChaserButton = captureLocation(value);
    }

    @ConfigOption(path = "spawns.spectator")
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "left-area.area-pos1")
    private Vector leftAreaAreaPos1;

    @ConfigOption(path = "left-area.area-pos2")
    private Vector leftAreaAreaPos2;

    @ConfigOption(path = "left-area.chaser-spawn-point")
    private ConfiguredLocation leftAreaChaserSpawnPoint;

    public Location getLeftAreaChaserSpawnPoint() {
        return resolveLocation(leftAreaChaserSpawnPoint);
    }

    public void setLeftAreaChaserSpawnPoint(Location value) {
        this.leftAreaChaserSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "left-area.escapee-spawn-points")
    private List<ConfiguredLocation> leftAreaEscapeeSpawnPoints;

    @ConfigOption(path = "right-area.area-pos1")
    private Vector rightAreaAreaPos1;

    @ConfigOption(path = "right-area.area-pos2")
    private Vector rightAreaAreaPos2;

    @ConfigOption(path = "right-area.chaser-spawn-point")
    private ConfiguredLocation rightAreaChaserSpawnPoint;

    public Location getRightAreaChaserSpawnPoint() {
        return resolveLocation(rightAreaChaserSpawnPoint);
    }

    public void setRightAreaChaserSpawnPoint(Location value) {
        this.rightAreaChaserSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "right-area.escapee-spawn-points")
    private List<ConfiguredLocation> rightAreaEscapeeSpawnPoints;

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return GameSpawnResolver.first(
                this.getRightAreaChaserSpawnPoint(),
                this.getLeftAreaChaserSpawnPoint(),
                GameSpawnResolver.firstPoint(this, this.getRightAreaEscapeeSpawnPoints()),
                GameSpawnResolver.firstPoint(this, this.getLeftAreaEscapeeSpawnPoints()));
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        int members =
                leftAreaChaserSpawnPoint == null || rightAreaChaserSpawnPoint == null
                        ? 0
                        : 1
                                + Math.min(
                                        FormalCapacity.distinct(leftAreaEscapeeSpawnPoints),
                                        FormalCapacity.distinct(rightAreaEscapeeSpawnPoints));
        return FormalCapacity.sides(
                Math.min(copyCount, selectedArenas),
                members,
                "replication.count / left-area,right-area.chaser-spawn-point,escapee-spawn-points");
    }
}
