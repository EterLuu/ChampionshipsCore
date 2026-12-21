package ink.ziip.championshipscore.spi.game.world;

import java.util.concurrent.CompletionStage;

public interface RemoteWorldControl {
    CompletionStage<Void> abortForReload();

    CompletionStage<Boolean> stopTestMatches();

    void releaseFinishedEventMatches();
}
