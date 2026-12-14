package ink.ziip.championshipscore.games.lasershowdown;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.lasershowdown.runtime.LaserShowdownTeamArea;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

public class LaserShowdownManager extends BaseGameInstanceManager<LaserShowdownTeamArea> {
    public LaserShowdownManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.LaserShowdown, this::registerExisting);
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        var config = new LaserShowdownConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.LaserShowdown, config, "")) return false;
        areas.put(name, new LaserShowdownTeamArea(plugin, config));
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String worldName) {
        return registerExisting(name);
    }

    private synchronized boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        var config = new LaserShowdownConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.LaserShowdown);
        if (!loadConfiguredWorld(GameTypeEnum.LaserShowdown, config)) return false;
        areas.put(name, new LaserShowdownTeamArea(plugin, config));
        return true;
    }
}
