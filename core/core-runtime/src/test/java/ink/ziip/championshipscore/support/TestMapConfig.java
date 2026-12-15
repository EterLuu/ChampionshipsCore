package ink.ziip.championshipscore.support;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Location;
import org.bukkit.util.Vector;

public class TestMapConfig extends BaseGameConfig {
    @Override
    public GameTypeEnum gameType() {
        return null;
    }

    public TestMapConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public String getFolderName() {
        return "maps/";
    }

    @Override
    public String getResourceName() {
        return "maps/template.yml";
    }

    @Override
    public int getLatestVersion() {
        return 1;
    }

    @Override
    public Vector getAreaPos1() {
        return null;
    }

    @Override
    public Vector getAreaPos2() {
        return null;
    }

    @lombok.Getter @lombok.Setter private Location spectatorSpawnPoint;
}
