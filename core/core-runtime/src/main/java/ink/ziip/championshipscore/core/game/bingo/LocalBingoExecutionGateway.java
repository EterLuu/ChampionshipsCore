package ink.ziip.championshipscore.core.game.bingo;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.spi.game.bingo.BingoExecutionGateway;
import ink.ziip.championshipscore.spi.game.bingo.BingoExecutionMode;
import ink.ziip.championshipscore.spi.game.bingo.BingoStartRequest;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;

/**
 * Adapter around the existing in-process Bingo instance; used until remote mode is explicitly
 * enabled.
 */
public final class LocalBingoExecutionGateway implements BingoExecutionGateway<ChampionshipTeam> {
    private final Predicate<BingoStartRequest<ChampionshipTeam>> starter;

    public LocalBingoExecutionGateway(Predicate<BingoStartRequest<ChampionshipTeam>> starter) {
        this.starter = Objects.requireNonNull(starter, "starter");
    }

    @Override
    public BingoExecutionMode mode() {
        return BingoExecutionMode.LOCAL;
    }

    @Override
    public boolean canStart(BingoStartRequest<ChampionshipTeam> request) {
        // Local start performs the authoritative arena/roster check atomically.  Returning true
        // here
        // preserves the historical countdown behaviour; the start result is still checked by it.
        return true;
    }

    @Override
    public CompletionStage<Boolean> start(BingoStartRequest<ChampionshipTeam> request) {
        return CompletableFuture.completedFuture(
                starter.test(Objects.requireNonNull(request, "request")));
    }
}
