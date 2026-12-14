package ink.ziip.championshipscore.api.game.acerace;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.api.game.acerace.editor.AceRaceCourseEditor;
import ink.ziip.championshipscore.api.game.acerace.runtime.AceRaceArea;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import org.bukkit.GameRules;
import org.bukkit.World;

import java.io.File;

public class AceRaceManager extends BaseGameInstanceManager<AceRaceArea> {

    @lombok.Getter private final AceRaceCourseEditor editor;

    public AceRaceManager(CorePlugin plugin) {
        super(plugin);
        editor = new AceRaceCourseEditor(plugin);
    }

    @Override
    public void load() {
        if (!loadArenaWorld("acerace")) return;
        World world = plugin.getServer().getWorld("acerace");
        if (world != null) world.setGameRule(GameRules.FALL_DAMAGE, false);
        deferMapLoad(
                () -> {
                    loadMapDefinitions(
                            new File(plugin.getDataFolder(), "acerace"),
                            (name, file) -> registerExisting(name));
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        var config = new AceRaceConfig(plugin, name);
        if (!config.createDraft(plugin.getFolder(), "")) return false;
        createInstances(name, config);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String worldName) {
        return registerExisting(name);
    }

    private synchronized boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        var config = new AceRaceConfig(plugin, name);
        if (!config.initializeConfigurationChecked(plugin.getFolder())) return false;
        createInstances(name, config);
        return true;
    }

    private void createInstances(String mapName, AceRaceConfig config) {
        createMapInstances(
                mapName,
                plugin.getConfigurationManager()
                        .getCCConfig()
                        .dailyGame(GameTypeEnum.AceRace)
                        .concurrentInstances(),
                index -> new AceRaceArea(plugin, config, index, false));
    }

    @Override
    protected boolean allowsSharedMapWorlds() {
        return true;
    }
}
