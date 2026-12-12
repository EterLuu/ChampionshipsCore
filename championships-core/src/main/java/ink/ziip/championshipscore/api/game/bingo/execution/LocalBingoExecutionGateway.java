package ink.ziip.championshipscore.api.game.bingo.execution;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;

/**
 * Adapter around the existing in-process Bingo instance; used until remote mode is explicitly
 * enabled.
 */
public final class LocalBingoExecutionGateway implements BingoExecutionGateway {
    private final Predicate<BingoStartRequest> starter;

    public LocalBingoExecutionGateway(Predicate<BingoStartRequest> starter) {
        this.starter = Objects.requireNonNull(starter, "starter");
    }

    @Override
    public BingoExecutionMode mode() {
        return BingoExecutionMode.LOCAL;
    }

    @Override
    public boolean canStart(BingoStartRequest request) {
        // Local start performs the authoritative arena/roster check atomically.  Returning true
        // here
        // preserves the historical countdown behaviour; the start result is still checked by it.
        return true;
    }

    @Override
    public CompletionStage<Boolean> start(BingoStartRequest request) {
        return CompletableFuture.completedFuture(
                starter.test(Objects.requireNonNull(request, "request")));
    }
}
