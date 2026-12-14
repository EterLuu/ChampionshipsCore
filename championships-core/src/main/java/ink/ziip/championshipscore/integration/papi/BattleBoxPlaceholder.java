package ink.ziip.championshipscore.integration.papi;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.battlebox.presentation.BattleBoxExpansion;

/** Retains the public expansion class and constructor used by existing integrations. */
public class BattleBoxPlaceholder extends BattleBoxExpansion {
    public BattleBoxPlaceholder(ChampionshipsCore plugin) {
        super(plugin);
    }
}
