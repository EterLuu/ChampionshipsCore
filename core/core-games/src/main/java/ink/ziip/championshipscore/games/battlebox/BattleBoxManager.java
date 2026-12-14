package ink.ziip.championshipscore.games.battlebox;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.battlebox.runtime.BattleBoxArea;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.io.File;

public class BattleBoxManager extends BaseGameInstanceManager<BattleBoxArea> {

    public BattleBoxManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        loadMapDefinitions(
                new File(plugin.getDataFolder(), "battlebox"),
                (name, file) -> {
                    var config = new BattleBoxConfig(plugin, name);
                    config.initializeConfiguration(plugin.getFolder());
                    if (!loadConfiguredWorld(GameTypeEnum.BattleBox, config)) return;
                    createInstances(name, config);
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        BattleBoxConfig battleBoxConfig = new BattleBoxConfig(plugin, name);
        if (!battleBoxConfig.createDraft(plugin.getFolder(), "")) return false;

        createInstances(name, battleBoxConfig);
        return true;
    }

    /**
     * Returns the map's permanently allocated instances, growing the pool after a prepare count
     * change.
     */
    private void createInstances(String mapName, BattleBoxConfig config) {
        createMapInstances(
                mapName,
                config.getCopyCount(),
                index -> new BattleBoxArea(plugin, config, index, false));
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        BattleBoxConfig config = new BattleBoxConfig(plugin, name);
        config.initializeConfiguration(plugin.getFolder());
        createInstances(name, config);
        return true;
    }

    @Override
    public synchronized void refreshMapInstances(@NotNull String mapName) {
        var first = getArea(mapName);
        if (first == null) return;
        var config = (BattleBoxConfig) first.mapDefinition();
        resizeMapInstances(
                mapName,
                config.getCopyCount(),
                index -> new BattleBoxArea(plugin, config, index, false));
    }
}
