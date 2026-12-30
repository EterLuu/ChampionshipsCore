package ink.ziip.championshipscore.support;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Location;
import org.bukkit.util.Vector;

public class TestMapConfig extends BaseGameConfig {
    private final GameTypeEnum game;

    public TestMapConfig(RuntimePlugin plugin, GameTypeEnum game, String name) {
        super(plugin, name);
        this.game = game;
    }

    @Override
    public GameTypeEnum gameType() {
        return game;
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
        return 2;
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
