package ink.ziip.championshipscore.integration.papi;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.craftingfeast.presentation.CraftingFeastExpansion;

/** Retains the public expansion class and constructor used by existing integrations. */
public final class CraftingFeastPlaceholder extends CraftingFeastExpansion {
    public CraftingFeastPlaceholder(ChampionshipsCore plugin) {
        super(plugin);
    }
}
