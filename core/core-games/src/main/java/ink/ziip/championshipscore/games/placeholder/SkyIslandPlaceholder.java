package ink.ziip.championshipscore.games.placeholder;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.skyisland.SkyIslandManager;
import ink.ziip.championshipscore.games.skyisland.presentation.SkyIslandExpansion;

/** Retains the public expansion class and constructor used by existing integrations. */
public class SkyIslandPlaceholder extends SkyIslandExpansion {
    public SkyIslandPlaceholder(RuntimePlugin plugin, GameModule<SkyIslandManager> module) {
        super(plugin, module);
    }
}
