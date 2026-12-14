package ink.ziip.championshipscore.integration.papi;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.acerace.presentation.AceRaceExpansion;

/** Retains the public expansion class and constructor used by existing integrations. */
public class AceRacePlaceholder extends AceRaceExpansion {
    public AceRacePlaceholder(CorePlugin plugin) {
        super(plugin);
    }
}
