package ink.ziip.championshipscore.games.frosthunter;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.games.frosthunter.runtime.FrostHunterSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;

public final class FrostHunterManager
        extends ArenaSlotManager<FrostHunterConfig, ArenaSlot<FrostHunterConfig>> {
    public FrostHunterManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.FrostHunter, this::registerExisting);
    }

    private boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        var config = new FrostHunterConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.FrostHunter);
        register(config).loadPublishedMapOrDraft(World.Environment.NORMAL);
        return true;
    }

    private ArenaSlot<FrostHunterConfig> register(FrostHunterConfig config) {
        config.setAreaName(config.getConfigName());
        var slot =
                new ArenaSlot<>(plugin, GameTypeEnum.FrostHunter, config, FrostHunterSession::new);
        areas.put(config.getConfigName(), slot);
        return slot;
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        var config = new FrostHunterConfig(plugin, name);
        if (areas.containsKey(name)
                || !createTemplateDraft(GameTypeEnum.FrostHunter, config, worldName)) return false;
        register(config);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String worldName) {
        return registerExisting(name);
    }
}
