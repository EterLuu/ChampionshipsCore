package ink.ziip.championshipscore.games.craftingfeast;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.craftingfeast.mechanics.FeastVanillaRecipes;
import ink.ziip.championshipscore.games.craftingfeast.runtime.CraftingFeastArea;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.io.File;
import java.util.List;

public final class CraftingFeastManager extends BaseGameInstanceManager<CraftingFeastArea> {
    public CraftingFeastManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        File folder = new File(plugin.getDataFolder(), "craftingfeast/areas");
        loadMapDefinitions(folder, this::loadDefinition);
    }

    private void loadDefinition(String name, File file) {
        CraftingFeastConfig config = new CraftingFeastConfig(plugin, name);
        config.initializeConfiguration(plugin.getFolder());
        if (!loadConfiguredWorld(GameTypeEnum.CraftingFeast, config)) return;
        if (config.isPreparePublished()) {
            try {
                // isPrepareReady() hides the reason; name any configuration or recipe gap once.
                config.validate();
                FeastVanillaRecipes.validate(config);
            } catch (RuntimeException failure) {
                plugin.getLogger()
                        .warning(
                                LogText.formatModuleLog(
                                        "CraftingFeast",
                                        MessageConfig.codeText("crafting-feast-manager.validation"),
                                        MessageConfig.codeText(
                                                "crafting-feast-manager.cannot-start",
                                                name,
                                                failure.getMessage())));
            }
        }
        CraftingFeastArea area = new CraftingFeastArea(plugin, config);
        registerMapInstances(name, List.of(area));
        area.initialize();
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        String targetWorld = worldName == null ? "" : worldName.trim();
        if (!targetWorld.isEmpty() && !loadArenaWorld(targetWorld)) return false;
        CraftingFeastConfig config = new CraftingFeastConfig(plugin, name);
        if (!config.createDraft(plugin.getFolder(), targetWorld)) return false;
        CraftingFeastArea area = new CraftingFeastArea(plugin, config);
        registerMapInstances(name, List.of(area));
        area.initialize();
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        loadDefinition(
                name, new File(plugin.getDataFolder(), "craftingfeast/areas/" + name + ".yml"));
        return areas.containsKey(name);
    }
}
