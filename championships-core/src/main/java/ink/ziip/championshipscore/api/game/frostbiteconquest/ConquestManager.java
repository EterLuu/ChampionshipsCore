package ink.ziip.championshipscore.api.game.frostbiteconquest;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.frostbite.runtime.FrostbiteMapManager;
import ink.ziip.championshipscore.api.game.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.api.game.frostbiteconquest.runtime.ConquestArea;

public final class ConquestManager extends FrostbiteMapManager<ConquestConfig, ConquestArea> {
    public ConquestManager(ChampionshipsCore plugin) {
        super(plugin, "frostbite-conquest");
    }

    @Override
    protected ConquestConfig newConfig(String name) {
        return new ConquestConfig(plugin, name);
    }

    @Override
    protected ConquestArea createArea(ConquestConfig config, boolean draft) {
        return new ConquestArea(plugin, config, draft, config.getAreaName());
    }
}
