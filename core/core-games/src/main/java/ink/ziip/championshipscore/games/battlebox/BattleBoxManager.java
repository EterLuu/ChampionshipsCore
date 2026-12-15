package ink.ziip.championshipscore.games.battlebox;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.battlebox.runtime.BattleBoxSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

public class BattleBoxManager
        extends ArenaSlotManager<BattleBoxConfig, ArenaSlot<BattleBoxConfig>> {
    public BattleBoxManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(
                GameTypeEnum.BattleBox,
                name -> {
                    var config = new BattleBoxConfig(plugin, name);
                    config.initializeActiveTemplate(GameTypeEnum.BattleBox);
                    if (!loadConfiguredWorld(GameTypeEnum.BattleBox, config)) return;
                    createInstances(name, config);
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        BattleBoxConfig battleBoxConfig = new BattleBoxConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.BattleBox, battleBoxConfig, "")) return false;

        createInstances(name, battleBoxConfig);
        return true;
    }

    /**
     * Returns the map's permanently allocated instances, growing the pool after a prepare count
     * change.
     */
    private void createInstances(String mapName, BattleBoxConfig config) {
        createMapInstances(mapName, config.getCopyCount(), index -> createSlot(config, index));
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        BattleBoxConfig config = new BattleBoxConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.BattleBox);
        createInstances(name, config);
        return true;
    }

    @Override
    public synchronized void refreshMapInstances(@NotNull String mapName) {
        var first = getArea(mapName);
        if (first == null) return;
        var config = first.mapDefinition();
        resizeMapInstances(mapName, config.getCopyCount(), index -> createSlot(config, index));
    }

    private ArenaSlot<BattleBoxConfig> createSlot(BattleBoxConfig config, int index) {
        return new ArenaSlot<>(
                plugin,
                GameTypeEnum.BattleBox,
                config,
                index,
                c -> BattleBoxSession.venue(c, index),
                BattleBoxSession::new);
    }
}
