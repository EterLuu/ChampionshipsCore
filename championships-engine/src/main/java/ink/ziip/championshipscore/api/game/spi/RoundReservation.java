package ink.ziip.championshipscore.api.game.spi;

import java.util.concurrent.CompletionStage;

public interface RoundReservation {
    CompletionStage<Boolean> readiness();

    void close();
}
