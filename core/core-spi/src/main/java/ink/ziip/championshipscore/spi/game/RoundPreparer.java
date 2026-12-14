package ink.ziip.championshipscore.spi.game;

public interface RoundPreparer {
    RoundReservation prepareUpcomingEventRound(GameExecutionContext owner);
}
