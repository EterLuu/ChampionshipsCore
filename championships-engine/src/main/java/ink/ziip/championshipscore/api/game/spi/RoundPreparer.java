package ink.ziip.championshipscore.api.game.spi;

import ink.ziip.championshipscore.api.game.start.GameExecutionContext;

public interface RoundPreparer {
    RoundReservation prepareUpcomingEventRound(GameExecutionContext owner);
}
