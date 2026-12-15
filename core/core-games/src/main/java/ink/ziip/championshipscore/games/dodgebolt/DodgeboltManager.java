package ink.ziip.championshipscore.games.dodgebolt;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.games.dodgebolt.runtime.DodgeboltSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

public final class DodgeboltManager
        extends ArenaSlotManager<DodgeboltConfig, ArenaSlot<DodgeboltConfig>> {
    public DodgeboltManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(
                GameTypeEnum.Dodgebolt,
                name -> {
                    var config = new DodgeboltConfig(plugin, name);
                    config.initializeActiveTemplate(GameTypeEnum.Dodgebolt);
                    ArenaSlot<DodgeboltConfig> area = createSlot(config, name);
                    areas.put(name, area);
                    area.loadPublishedMapOrDraft(org.bukkit.World.Environment.NORMAL);
                });
    }

    @Override
    public void unload() {
        for (ArenaSlot<DodgeboltConfig> area : areas.values()) {
            if (area.getGameStageEnum() != GameStageEnum.WAITING) area.endGame();
        }
        clearAreas();
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        DodgeboltConfig config = new DodgeboltConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.Dodgebolt, config, "")) return false;
        ArenaSlot<DodgeboltConfig> area = createSlot(config, name);
        areas.put(name, area);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        DodgeboltConfig config = new DodgeboltConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.Dodgebolt);
        ArenaSlot<DodgeboltConfig> area = createSlot(config, name);
        areas.put(name, area);
        area.loadPublishedMapOrDraft(org.bukkit.World.Environment.NORMAL);
        return true;
    }

    public CompletableFuture<Boolean> saveArea(String name) {
        ArenaSlot<DodgeboltConfig> area = areas.get(name);
        return area == null || area.getGameStageEnum() != GameStageEnum.WAITING
                ? CompletableFuture.completedFuture(false)
                : area.saveMap(World.Environment.NORMAL);
    }

    private ArenaSlot<DodgeboltConfig> createSlot(DodgeboltConfig config, String name) {
        config.setAreaName(name);
        return new DodgeboltSlot(plugin, config);
    }
}
