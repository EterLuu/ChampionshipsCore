package ink.ziip.championshipscore.core.game.manager;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;

/**
 * Source bridge for managers whose areas still own gameplay. All pooling lives in ArenaSlotManager.
 */
public abstract class BaseGameInstanceManager<T extends BaseGameInstance>
        extends ArenaSlotManager<BaseGameConfig, T> {
    public BaseGameInstanceManager(RuntimePlugin plugin) {
        super(plugin);
    }
}
