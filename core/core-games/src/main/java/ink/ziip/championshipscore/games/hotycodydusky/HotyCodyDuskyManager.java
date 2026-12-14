package ink.ziip.championshipscore.games.hotycodydusky;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.hotycodydusky.runtime.HotyCodyDuskyTeamArea;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

/** A map registers one round owner, independently of its physical copy count. */
public class HotyCodyDuskyManager extends BaseGameInstanceManager<HotyCodyDuskyTeamArea> {
    public HotyCodyDuskyManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {

        loadTemplateDefinitions(
                GameTypeEnum.HotyCodyDusky,
                name -> {
                    var config = new HotyCodyDuskyConfig(plugin, name);
                    config.initializeActiveTemplate(GameTypeEnum.HotyCodyDusky);
                    if (!loadConfiguredWorld(GameTypeEnum.HotyCodyDusky, config)) return;
                    config.loadFileOptions();
                    areas.put(name, new HotyCodyDuskyTeamArea(plugin, config));
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String world) {
        if (areas.containsKey(name)) return false;
        var config = new HotyCodyDuskyConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.HotyCodyDusky, config, "")) return false;
        areas.put(name, new HotyCodyDuskyTeamArea(plugin, config));
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String world) {
        if (areas.containsKey(name)) return false;
        var config = new HotyCodyDuskyConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.HotyCodyDusky);
        areas.put(name, new HotyCodyDuskyTeamArea(plugin, config));
        return true;
    }
}
