package ink.ziip.championshipscore.integration.papi;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.buildmart.presentation.BuildMartExpansion;

/** Retains the public expansion class and constructor used by existing integrations. */
public class BuildMartPlaceholder extends BuildMartExpansion {
    public BuildMartPlaceholder(ChampionshipsCore plugin) {
        super(plugin);
    }
}
