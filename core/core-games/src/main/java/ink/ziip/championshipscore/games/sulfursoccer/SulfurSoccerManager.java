package ink.ziip.championshipscore.games.sulfursoccer;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.games.sulfursoccer.runtime.SulfurSoccerSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

public final class SulfurSoccerManager
        extends ArenaSlotManager<SulfurSoccerConfig, ArenaSlot<SulfurSoccerConfig>> {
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
                    ArenaSlot<SulfurSoccerConfig> area = createSlot(config, name);
                    areas.put(name, area);
                    area.loadPublishedMapOrDraft(org.bukkit.World.Environment.NORMAL);
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        SulfurSoccerConfig config = new SulfurSoccerConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.SulfurSoccer, config, "")) return false;
        ArenaSlot<SulfurSoccerConfig> area = createSlot(config, name);
        areas.put(name, area);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        SulfurSoccerConfig config = new SulfurSoccerConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.SulfurSoccer);
        ArenaSlot<SulfurSoccerConfig> area = createSlot(config, name);
        areas.put(name, area);
        area.loadPublishedMapOrDraft(org.bukkit.World.Environment.NORMAL);
        return true;
    }

    public CompletableFuture<Boolean> saveArea(String name) {
        ArenaSlot<SulfurSoccerConfig> area = areas.get(name);
        return area == null || area.getGameStageEnum() != GameStageEnum.WAITING
                ? CompletableFuture.completedFuture(false)
                : area.saveMap(World.Environment.NORMAL);
    }

    private ArenaSlot<SulfurSoccerConfig> createSlot(SulfurSoccerConfig config, String name) {
        config.setAreaName(name);
        return new SulfurSoccerSlot(plugin, config);
    }
}
