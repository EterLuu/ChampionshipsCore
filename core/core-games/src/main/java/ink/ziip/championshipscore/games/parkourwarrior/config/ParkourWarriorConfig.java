package ink.ziip.championshipscore.games.parkourwarrior.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

@Getter
@Setter
public class ParkourWarriorConfig extends BaseGameConfig {
    private final String resourceName = "parkourwarrior/area.yml";
    private final String folderName = "parkourwarrior/";

    public ParkourWarriorConfig(@NotNull RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public int getLatestVersion() {
        return 3;
    }

    @ConfigOption(path = "timer")
    private int timer;

    @ConfigOption(path = "sudden-death")
    private int suddenDeath;

    @ConfigOption(path = "area-pos1")
    private Vector areaPos1;

    @ConfigOption(path = "area-pos2")
    private Vector areaPos2;

    @ConfigOption(path = "spectator-spawn-point")
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "player-spawn-point")
    private ConfiguredLocation playerSpawnPoint;

    public Location getPlayerSpawnPoint() {
        return resolveLocation(playerSpawnPoint);
    }

    public void setPlayerSpawnPoint(Location value) {
        this.playerSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "points.2star")
    private int points2;

    @ConfigOption(path = "points.3star")
    private int points3;

    @ConfigOption(path = "points.4star")
    private int points4;

    @ConfigOption(path = "points.5star")
    private int points5;

    @ConfigOption(path = "points.gradient")
    private int pointsGradient;

    @ConfigOption(path = "final-points.easy")
    private double finalPointsEasy;

    @ConfigOption(path = "final-points.normal")
    private double finalPointsNormal;

    @ConfigOption(path = "final-points.hard")
    private double finalPointsHard;

    @ConfigOption(path = "checkpoints")
    private ConfigurationSection checkpoints;

    /** Ensures newly-created maps have a mutable checkpoint root for the guided editor. */
    public ConfigurationSection ensureCheckpoints() {
        if (checkpoints == null) {
            checkpoints = configuration.createSection("checkpoints");
        }
        return checkpoints;
    }

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        return this.getPlayerSpawnPoint();
    }
}
