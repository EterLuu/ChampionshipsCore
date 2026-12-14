package ink.ziip.championshipscore.games.acerace;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.acerace.editor.AceRaceCourseEditor;
import ink.ziip.championshipscore.games.acerace.runtime.AceRaceArea;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.GameRules;
import org.bukkit.World;

public class AceRaceManager extends BaseGameInstanceManager<AceRaceArea> {

    @lombok.Getter private final AceRaceCourseEditor editor;

    public AceRaceManager(RuntimePlugin plugin) {
        super(plugin);
        editor = new AceRaceCourseEditor(plugin);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.AceRace, this::registerExisting);
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        var config = new AceRaceConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.AceRace, config, "")) return false;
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
        config.initializeActiveTemplate(GameTypeEnum.AceRace);
        if (!loadConfiguredWorld(GameTypeEnum.AceRace, config)) return false;
        World world =
                config.getConfiguredWorld().isBlank()
                        ? null
                        : plugin.getServer().getWorld(config.getConfiguredWorld());
        if (world != null) world.setGameRule(GameRules.FALL_DAMAGE, false);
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
}
