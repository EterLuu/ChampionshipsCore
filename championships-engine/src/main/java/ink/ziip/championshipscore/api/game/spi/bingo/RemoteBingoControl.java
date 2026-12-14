package ink.ziip.championshipscore.api.game.spi.bingo;

import java.util.concurrent.CompletionStage;

public interface RemoteBingoControl {
    CompletionStage<Void> abortForReload();

    CompletionStage<Boolean> stopTestMatches();

    void releaseFinishedEventMatches();
}
