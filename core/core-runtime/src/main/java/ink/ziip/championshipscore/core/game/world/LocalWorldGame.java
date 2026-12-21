package ink.ziip.championshipscore.core.game.world;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.spi.game.world.WorldStartRequest;

public interface LocalWorldGame {
    boolean localWorldReady();

    boolean startLocalWorld(
            WorldStartRequest<ChampionshipTeam> request,
            java.util.function.Predicate<ink.ziip.championshipscore.core.game.slot.ArenaSlot<?>>
                    admit);
}
