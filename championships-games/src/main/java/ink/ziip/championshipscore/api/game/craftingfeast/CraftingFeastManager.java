package ink.ziip.championshipscore.api.game.craftingfeast;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.api.game.craftingfeast.mechanics.FeastVanillaRecipes;
import ink.ziip.championshipscore.api.game.craftingfeast.runtime.CraftingFeastArea;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.configuration.config.CCConfig;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.List;

public final class CraftingFeastManager extends BaseGameInstanceManager<CraftingFeastArea> {
    public CraftingFeastManager(CorePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        deferMapLoad(
                () -> {
                    File folder = new File(plugin.getDataFolder(), "craftingfeast/areas");
                    loadMapDefinitions(folder, this::loadDefinition);
                });
    }

    private void loadDefinition(String name, File file) {
        String worldName = YamlConfiguration.loadConfiguration(file).getString("world-name", "");
        if (!worldName.isBlank() && !loadArenaWorld(worldName)) return;
        CraftingFeastConfig config = new CraftingFeastConfig(plugin, name);
        config.initializeConfiguration(plugin.getFolder());
        if (config.isPreparePublished() && !CCConfig.LAZY_ARENA_LOADING) {
            try {
                // isPrepareReady() hides the reason; name any configuration or recipe gap once.
                config.validate();
                FeastVanillaRecipes.validate(config);
            } catch (RuntimeException failure) {
                plugin.getLogger()
                        .warning(
                                "Crafting Feast map "
                                        + name
                                        + " cannot start: "
                                        + failure.getMessage());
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
