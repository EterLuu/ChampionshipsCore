package ink.ziip.championshipscore.games.battlebox.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.ArenaLayoutPlanner;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.games.battlebox.geometry.BattleBoxLayout;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.List;

@Getter
@Setter
public class BattleBoxConfig extends BaseGameConfig {
    private final String resourceName = "battlebox/map.yml";
    private final String folderName = "games/battlebox/";

    public BattleBoxConfig(RuntimePlugin championshipsCore, String areaName) {
        super(championshipsCore, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.BattleBox;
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
        Vector origin = copyLayoutOrigin == null ? BattleBoxLayout.FIRST : copyLayoutOrigin;
        Vector step = copyLayoutStep == null ? BattleBoxLayout.STEP : copyLayoutStep;
        return new RowArenaGrid(origin, step);
    }

    public @NotNull ArenaGrid prepareCopyGrid(@NotNull Vector size) {
        copyLayoutOrigin =
                areaPos1 == null || areaPos2 == null
                        ? BattleBoxLayout.FIRST.clone()
                        : Vector.getMinimum(areaPos1, areaPos2);
        copyLayoutStep = ArenaLayoutPlanner.rowStep(size);
        copySize = size.clone();
        return getCopyGrid();
    }

    @ConfigOption(path = "right-spawn-point")
    private ConfiguredLocation rightSpawnPoint;

    public Location getRightSpawnPoint() {
        return resolveLocation(rightSpawnPoint);
    }

    public void setRightSpawnPoint(Location value) {
        this.rightSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "left-spawn-point")
    private ConfiguredLocation leftSpawnPoint;

    public Location getLeftSpawnPoint() {
        return resolveLocation(leftSpawnPoint);
    }

    public void setLeftSpawnPoint(Location value) {
        this.leftSpawnPoint = captureLocation(value);
    }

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

    @ConfigOption(path = "spawns.spectator")
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "wool-pos1")
    private Vector woolPos1;

    @ConfigOption(path = "wool-pos2")
    private Vector woolPos2;

    @ConfigOption(path = "bounds.min")
    private Vector areaPos1;

    @ConfigOption(path = "bounds.max")
    private Vector areaPos2;

    @ConfigOption(path = "potion-spawn-points")
    private List<ConfiguredLocation> potionSpawnPoints;

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return GameSpawnResolver.first(this.getRightSpawnPoint(), this.getLeftSpawnPoint());
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        boolean valid =
                rightSpawnPoint != null
                        && leftSpawnPoint != null
                        && !rightSpawnPoint.toVector().equals(leftSpawnPoint.toVector());
        return FormalCapacity.sides(
                Math.min(copyCount, selectedArenas),
                valid ? FormalCapacity.ANY : 0,
                "replication.count / left-spawn-point,right-spawn-point");
    }
}
