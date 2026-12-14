package ink.ziip.championshipscore.games.skyisland;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.skyisland.runtime.SkyIslandArea;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.io.File;

public class SkyIslandManager extends BaseGameInstanceManager<SkyIslandArea> {
    private final GameTypeEnum game;

    public SkyIslandManager(RuntimePlugin plugin, GameTypeEnum game) {
        super(plugin);
        this.game = game;
    }

    @Override
    public void load() {
        deferMapLoad(
                () ->
                        loadMapDefinitions(
                                new File(plugin.getDataFolder(), game.commandName()),
                                (name, file) -> {
                                    var config = new SkyIslandConfig(plugin, game, name);
                                    config.initializeConfiguration(plugin.getFolder());
                                    register(config, false);
                                }));
    }

    private void register(SkyIslandConfig config, boolean draft) {
        var area = new SkyIslandArea(plugin, config, draft);
        areas.put(config.getConfigName(), area);
        if (!draft) area.preloadMap();
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        SkyIslandConfig config = new SkyIslandConfig(plugin, game, name);
        if (!config.createDraft(plugin.getFolder(), "")) return false;

        register(config, true);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        SkyIslandConfig config = new SkyIslandConfig(plugin, game, name);
        config.initializeConfiguration(plugin.getFolder());
        register(config, false);
        return true;
    }
}
