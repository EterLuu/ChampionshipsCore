package ink.ziip.championshipscore.games.decarnival.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.Vector;

@Getter
@Setter
public class DragonEggCarnivalConfig extends BaseGameConfig {
    private final String resourceName = "decarnival/map.yml";
    private final String folderName = "games/decarnival/";

    public DragonEggCarnivalConfig(RuntimePlugin championshipsCore, String areaName) {
        super(championshipsCore, areaName);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.DragonEggCarnival;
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

    @Override
    protected org.bukkit.Location configuredPlayerSpawn() {
        World world = GameSpawnResolver.world(this);
        return world == null ? null : new Location(world, 100D, 49D, 0D, 90F, 0F);
    }

    @Override
    public FormalCapacity formalCapacity(
            int selectedArenas) { // Both End platforms are generated at +/-100. The centre and
        // first spiral ring fit the 5x5 pad.
        return FormalCapacity.sides(1, PLATFORM_SPAWNS, "generated End platforms");
    }

    public static final int PLATFORM_SPAWNS = 9;
}
