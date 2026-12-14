package ink.ziip.championshipscore.games.frostbiteconquest;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.games.frostbite.runtime.FrostbiteMapManager;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.runtime.ConquestArea;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

public final class ConquestManager extends FrostbiteMapManager<ConquestConfig, ConquestArea> {
    public ConquestManager(RuntimePlugin plugin) {
        super(plugin, GameTypeEnum.FrostbiteConquest);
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
