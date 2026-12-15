package ink.ziip.championshipscore.games.tgttos;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tgttos.runtime.TGTTOSSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

public class TGTTOSManager extends ArenaSlotManager<TGTTOSConfig, ArenaSlot<TGTTOSConfig>> {
    public TGTTOSManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.TGTTOS, this::registerExisting);
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        var config = new TGTTOSConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.TGTTOS, config, "")) return false;
        areas.put(name, new ArenaSlot<>(plugin, GameTypeEnum.TGTTOS, config, TGTTOSSession::new));
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String worldName) {
        return registerExisting(name);
    }

    private synchronized boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        var config = new TGTTOSConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.TGTTOS);
        if (!loadConfiguredWorld(GameTypeEnum.TGTTOS, config)) return false;
        areas.put(name, new ArenaSlot<>(plugin, GameTypeEnum.TGTTOS, config, TGTTOSSession::new));
        return true;
    }
}
