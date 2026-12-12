package ink.ziip.championshipscore.api.game.lasershowdown;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.api.game.lasershowdown.runtime.LaserShowdownTeamArea;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;

import java.io.File;

public class LaserShowdownManager extends BaseGameInstanceManager<LaserShowdownTeamArea> {
    public LaserShowdownManager(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        if (!loadArenaWorld("lasershowdown")) return;
        deferMapLoad(
                () -> {
                    loadMapDefinitions(
                            new File(plugin.getDataFolder(), "lasershowdown"),
                            (name, file) -> registerExisting(name));
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        var config = new LaserShowdownConfig(plugin, name);
        if (!config.createDraft(plugin.getFolder(), "")) return false;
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
        if (!config.initializeConfigurationChecked(plugin.getFolder())) return false;
        areas.put(name, new LaserShowdownTeamArea(plugin, config));
        return true;
    }
}
