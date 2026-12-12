package ink.ziip.championshipscore.api.game.skyisland;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.api.game.skyisland.runtime.SkyIslandArea;

import org.jetbrains.annotations.NotNull;

import java.io.File;

public class SkyIslandManager extends BaseGameInstanceManager<SkyIslandArea> {
    private final GameTypeEnum game;

    public SkyIslandManager(ChampionshipsCore plugin, GameTypeEnum game) {
        super(plugin);
        this.game = game;
    }

    @Override
    public void load() {
        deferMapLoad(
                () ->
                        loadMapDefinitions(
                                new File(plugin.getDataFolder(), game.commandName()),
                                (name, file) ->
                                        register(new SkyIslandConfig(plugin, game, name), false)));
    }

    private void register(SkyIslandConfig config, boolean draft) {
        var area = new SkyIslandArea(plugin, config, draft);
        areas.put(config.getConfigName(), area);
        if (!draft) area.preloadMap();
    }

    @Override
    public boolean addArea(String name) {
        return false;
    }

    @Override
    public boolean addArea(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        SkyIslandConfig config = new SkyIslandConfig(plugin, game, name);
        config.initializeConfiguration(plugin.getFolder());
        config.setAreaName(name);
        config.bindConfiguredWorld("");
        config.saveOptions();

        register(config, true);
        return true;
    }

    @Override
    public synchronized boolean loadAreaAfterRename(
            @NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        SkyIslandConfig config = new SkyIslandConfig(plugin, game, name);
        config.initializeConfiguration(plugin.getFolder());
        register(config, false);
        return true;
    }
}
