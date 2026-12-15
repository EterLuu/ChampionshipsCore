package ink.ziip.championshipscore.core.game.session;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;

import java.util.*;

/**
 * Snapshot taken after world projection. The live roster may shrink while this input stays fixed.
 */
public record SessionContext<C extends BaseGameConfig>(
        ArenaSlot<C> slot,
        C config,
        GameExecutionContext context,
        List<ChampionshipTeam> teams,
        List<UUID> participants,
        List<Integer> activeSubArenas,
        boolean introductionEnabled) {
    public SessionContext {
        Objects.requireNonNull(slot);
        Objects.requireNonNull(config);
        Objects.requireNonNull(context);
        teams = List.copyOf(teams);
        participants = List.copyOf(participants);
        activeSubArenas = List.copyOf(activeSubArenas);
    }
}
