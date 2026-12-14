package ink.ziip.championshipscore.games.decarnival.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.Vector;

@Getter
@Setter
public class DragonEggCarnivalConfig extends BaseGameConfig {
    private final String resourceName = "decarnival/area.yml";
    private final String folderName = "decarnival/";

    public DragonEggCarnivalConfig(RuntimePlugin championshipsCore, String areaName) {
        super(championshipsCore, areaName);
    }

    @Override
    public int getLatestVersion() {
        return 4;
    }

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

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        World world = GameSpawnResolver.world(this);
        return world == null ? null : new Location(world, 100D, 49D, 0D, 90F, 0F);
    }
}
