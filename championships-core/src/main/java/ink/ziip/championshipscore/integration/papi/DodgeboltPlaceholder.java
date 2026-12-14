package ink.ziip.championshipscore.integration.papi;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.dodgebolt.presentation.DodgeboltExpansion;

/** Retains the public expansion class and constructor used by existing integrations. */
public class DodgeboltPlaceholder extends DodgeboltExpansion {
    public DodgeboltPlaceholder(ChampionshipsCore plugin) {
        super(plugin);
    }
}
