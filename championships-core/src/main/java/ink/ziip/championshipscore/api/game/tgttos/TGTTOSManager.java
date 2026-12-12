package ink.ziip.championshipscore.api.game.tgttos;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.api.game.tgttos.runtime.TGTTOSTeamArea;

import java.io.File;

public class TGTTOSManager extends BaseGameInstanceManager<TGTTOSTeamArea> {
    public TGTTOSManager(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        if (!loadArenaWorld("tgttos")) return;
        deferMapLoad(
                () -> {
                    loadMapDefinitions(
                            new File(plugin.getDataFolder(), "tgttos"),
                            (name, file) -> registerExisting(name));
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        var config = new TGTTOSConfig(plugin, name);
        if (!config.createDraft(plugin.getFolder(), "")) return false;
        areas.put(name, new TGTTOSTeamArea(plugin, config));
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String worldName) {
        return registerExisting(name);
    }

    private synchronized boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        var config = new TGTTOSConfig(plugin, name);
        if (!config.initializeConfigurationChecked(plugin.getFolder())) return false;
        areas.put(name, new TGTTOSTeamArea(plugin, config));
        return true;
    }

    @Override
    protected boolean allowsSharedMapWorlds() {
        return true;
    }
}
