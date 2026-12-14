package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.entry.GameStatusEntry;

import java.util.Optional;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.function.Supplier;

/** One undo request. Only the main thread can stop arenas or authorize the database write. */
final class EventUndo {
    private final Executor main;
    private final CompletableFuture<Optional<GameTypeEnum>> result = new CompletableFuture<>();

    EventUndo(Executor main) {
        this.main = main;
    }

    void cancel() {
        result.cancel(false);
    }

    CompletionStage<Optional<GameTypeEnum>> execute(
            Supplier<CompletionStage<Optional<GameStatusEntry>>> latest,
            Function<GameTypeEnum, CompletionStage<Void>> stop,
            Function<GameStatusEntry, CompletionStage<Void>> undo) {
        try {
            latest.get()
                    .thenComposeAsync(
                            target ->
                                    target.map(row -> releaseThenUndo(row, stop, undo))
                                            .orElseGet(
                                                    () ->
                                                            CompletableFuture.completedFuture(
                                                                    Optional.empty())),
                            main)
                    .handleAsync(
                            (value, error) -> {
                                if (error == null) result.complete(value);
                                else result.completeExceptionally(error);
                                return null;
                            },
                            main)
                    .exceptionally(
                            error -> {
                                result.completeExceptionally(error);
                                return null;
                            });
        } catch (RuntimeException failure) {
            result.completeExceptionally(failure);
        }
        return result.minimalCompletionStage();
    }

    private CompletionStage<Optional<GameTypeEnum>> releaseThenUndo(
            GameStatusEntry row,
            Function<GameTypeEnum, CompletionStage<Void>> stop,
            Function<GameStatusEntry, CompletionStage<Void>> undo) {
        checkActive();
        return stop.apply(row.getGame())
                .thenComposeAsync(
                        ignored -> {
                            checkActive();
                            return undo.apply(row);
                        },
                        main)
                .thenApply(ignored -> Optional.of(row.getGame()));
    }

    private void checkActive() {
        if (result.isDone()) throw new CancellationException("Event undo was cancelled");
    }
}
