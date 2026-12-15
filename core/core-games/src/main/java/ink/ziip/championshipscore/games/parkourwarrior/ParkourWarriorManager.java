package ink.ziip.championshipscore.games.parkourwarrior;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.venue.MultiplexedTrackVenue;
import ink.ziip.championshipscore.core.game.venue.SingleArenaVenue;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.parkourwarrior.runtime.ParkourWarriorSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

public class ParkourWarriorManager
        extends ArenaSlotManager<ParkourWarriorConfig, ArenaSlot<ParkourWarriorConfig>> {
    public ParkourWarriorManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.ParkourWarrior, this::registerExisting);
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        var config = new ParkourWarriorConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.ParkourWarrior, config, "")) return false;
        createInstances(name, config);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String worldName) {
        return registerExisting(name);
    }

    private synchronized boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        var config = new ParkourWarriorConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.ParkourWarrior);
        if (!loadConfiguredWorld(GameTypeEnum.ParkourWarrior, config)) return false;
        createInstances(name, config);
        return true;
    }

    private void createInstances(String mapName, ParkourWarriorConfig config) {
        createMapInstances(
                mapName,
                plugin.getConfigurationManager()
                        .getCCConfig()
                        .dailyGame(GameTypeEnum.ParkourWarrior)
                        .concurrentInstances(),
                index -> createSlot(config, index));
    }

    private ArenaSlot<ParkourWarriorConfig> createSlot(ParkourWarriorConfig config, int index) {
        return new ArenaSlot<>(
                plugin,
                GameTypeEnum.ParkourWarrior,
                config,
                index,
                c -> new MultiplexedTrackVenue(SingleArenaVenue.from(c), index),
                ParkourWarriorSession::new);
    }
}
