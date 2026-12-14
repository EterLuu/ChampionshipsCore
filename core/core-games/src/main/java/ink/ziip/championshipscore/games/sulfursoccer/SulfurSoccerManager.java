package ink.ziip.championshipscore.games.sulfursoccer;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.games.sulfursoccer.runtime.SulfurSoccerArea;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

public final class SulfurSoccerManager extends BaseGameInstanceManager<SulfurSoccerArea> {
    public SulfurSoccerManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(
                GameTypeEnum.SulfurSoccer,
                name -> {
                    var config = new SulfurSoccerConfig(plugin, name);
                    config.initializeActiveTemplate(GameTypeEnum.SulfurSoccer);
                    SulfurSoccerArea area = new SulfurSoccerArea(plugin, config, false, name);
                    areas.put(name, area);
                    area.preloadMap();
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        SulfurSoccerConfig config = new SulfurSoccerConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.SulfurSoccer, config, "")) return false;
        SulfurSoccerArea area = new SulfurSoccerArea(plugin, config, true, name);
        areas.put(name, area);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        SulfurSoccerConfig config = new SulfurSoccerConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.SulfurSoccer);
        SulfurSoccerArea area = new SulfurSoccerArea(plugin, config, false, name);
        areas.put(name, area);
        area.preloadMap();
        return true;
    }

    public CompletableFuture<Boolean> saveArea(String name) {
        SulfurSoccerArea area = areas.get(name);
        return area == null || area.getGameStageEnum() != GameStageEnum.WAITING
                ? CompletableFuture.completedFuture(false)
                : area.saveMap(World.Environment.NORMAL);
    }
}
