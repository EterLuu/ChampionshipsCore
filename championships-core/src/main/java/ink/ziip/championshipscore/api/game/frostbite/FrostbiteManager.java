package ink.ziip.championshipscore.api.game.frostbite;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.api.game.frostbite.runtime.FrostbiteArea;
import ink.ziip.championshipscore.api.game.frostbite.runtime.FrostbiteMapManager;

public final class FrostbiteManager extends FrostbiteMapManager<FrostbiteConfig, FrostbiteArea> {
    public FrostbiteManager(ChampionshipsCore plugin) {
        super(plugin, "frostbite-showdown");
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
