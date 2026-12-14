package ink.ziip.championshipscore.games.frostbite;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.frostbite.runtime.FrostbiteArea;
import ink.ziip.championshipscore.games.frostbite.runtime.FrostbiteMapManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

public final class FrostbiteManager extends FrostbiteMapManager<FrostbiteConfig, FrostbiteArea> {
    public FrostbiteManager(RuntimePlugin plugin) {
        super(plugin, GameTypeEnum.FrostbiteFrenzy);
    }

    @Override
    protected FrostbiteConfig newConfig(String name) {
        return new FrostbiteConfig(plugin, name);
    }

    @Override
    protected FrostbiteArea createArea(FrostbiteConfig config, boolean draft) {
        return new FrostbiteArea(plugin, config, draft, config.getAreaName());
    }
}
