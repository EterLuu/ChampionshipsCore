package ink.ziip.championshipscore.integration.papi;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.dodgebolt.presentation.DodgeboltExpansion;

/** Retains the public expansion class and constructor used by existing integrations. */
public class DodgeboltPlaceholder extends DodgeboltExpansion {
    public DodgeboltPlaceholder(CorePlugin plugin) {
        super(plugin);
    }
}
