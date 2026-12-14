package ink.ziip.championshipscore.spi.game;

import java.util.concurrent.CompletionStage;

public interface RoundReservation {
    CompletionStage<Boolean> readiness();

    void close();
}
