package ink.ziip.championshipscore.integration.papi;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.tntrun.presentation.TNTRunExpansion;

/** Retains the public expansion class and constructor used by existing integrations. */
public class TNTRunPlaceholder extends TNTRunExpansion {
    public TNTRunPlaceholder(CorePlugin plugin) {
        super(plugin);
    }
}
