package ink.ziip.championshipscore.core.game.bingo;

import ink.ziip.championshipscore.spi.game.bingo.BingoContent;

public interface BingoArenaProvider
        extends BingoContent, ink.ziip.championshipscore.core.game.world.LocalWorldGame {
    java.util.concurrent.CompletionStage<Boolean> prepareNextRound();
}
