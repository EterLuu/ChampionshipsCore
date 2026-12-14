package ink.ziip.championshipscore.integration.papi;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.skyisland.SkyIslandManager;
import ink.ziip.championshipscore.api.game.skyisland.presentation.SkyIslandExpansion;

/** Retains the public expansion class and constructor used by existing integrations. */
public class SkyIslandPlaceholder extends SkyIslandExpansion {
    public SkyIslandPlaceholder(ChampionshipsCore plugin, GameModule<SkyIslandManager> module) {
        super(plugin, module);
    }
}
