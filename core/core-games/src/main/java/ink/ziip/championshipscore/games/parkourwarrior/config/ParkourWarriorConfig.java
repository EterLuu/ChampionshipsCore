package ink.ziip.championshipscore.games.parkourwarrior.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

@Getter
@Setter
public class ParkourWarriorConfig extends BaseGameConfig {
    private final String resourceName = "parkourwarrior/map.yml";
    private final String folderName = "games/parkourwarrior/";

    public ParkourWarriorConfig(@NotNull RuntimePlugin plugin, String areaName) {
        super(plugin, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.ParkourWarrior;
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    @ConfigOption(path = "bounds.min")
    private Vector areaPos1;

    @ConfigOption(path = "bounds.max")
    private Vector areaPos2;

    @ConfigOption(path = "spawns.spectator")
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

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        return FormalCapacity.players(
                playerSpawnPoint == null ? 0 : FormalCapacity.ANY, "player-spawn-point");
    }
}
