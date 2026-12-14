package ink.ziip.championshipscore.spi.game.bingo;

import java.util.concurrent.CompletionStage;

public interface RemoteBingoControl {
    CompletionStage<Void> abortForReload();

    CompletionStage<Boolean> stopTestMatches();

    void releaseFinishedEventMatches();
}
