package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.worker.routing.WorkerDeparture;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/** Owns one match's release, including retries and its durable acknowledgement identity. */
public final class WorkerRelease implements AutoCloseable {
    public interface Effects {
        boolean terminal();

        List<UUID> participants();

        CompletionStage<Void> global(Supplier<CompletionStage<Void>> action);

        CompletionStage<Void> clear(List<UUID> ids, Runnable checkActive);

        CompletionStage<Void> depart(List<UUID> ids);

        CompletionStage<MatchEvent> reserveEvent(boolean reuse);

        CompletionStage<Void> stage(MatchEvent event);

        CompletionStage<Void> resetWorlds();

        CompletionStage<Void> publish(MatchEvent event);

        void failed(Throwable failure);
    }

    private final Effects effects;
    private final boolean reuseWorlds;
    private CompletableFuture<Void> attempt;
    private boolean closed;
    private CompletionStage<MatchEvent> releaseEvent;
    private CompletionStage<Void> promotion;

    public WorkerRelease(Effects effects, boolean reuseWorlds) {
        this.effects = effects;
        this.reuseWorlds = reuseWorlds;
    }

    public CompletionStage<Void> release() {
        CompletableFuture<Void> result;
        synchronized (this) {
            if (closed)
                return CompletableFuture.failedFuture(
                        new IllegalStateException("Bingo release closed"));
            if (attempt != null && !attempt.isCompletedExceptionally()) return attempt;
            result = new CompletableFuture<>();
            attempt = result;
        }
        // Start through a completed stage so synchronous failures also complete the shared attempt.
        CompletableFuture.completedFuture(null)
                .thenCompose(ignored -> global(result, () -> clearAndDepart(result)))
                .thenCompose(ignored -> reserveRelease(result))
                .thenCompose(event -> global(result, () -> acknowledge(result, event)))
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure != null) {
                                if (result.completeExceptionally(failure)) effects.failed(failure);
                            } else {
                                boolean active;
                                synchronized (this) {
                                    active = !closed && attempt == result;
                                }
                                if (active) result.complete(null);
                            }
                        });
        return result;
    }

    private CompletionStage<Void> clearAndDepart(CompletableFuture<Void> result) {
        if (!effects.terminal()) throw new IllegalStateException("Bingo match is not terminal");
        List<UUID> ids = List.copyOf(effects.participants());
        return effects.clear(ids, () -> checkActive(result))
                .toCompletableFuture()
                .copy()
                .orTimeout(WorkerDeparture.CLEANUP_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
                .thenCompose(ignored -> global(result, () -> effects.depart(ids)));
    }

    private synchronized CompletionStage<MatchEvent> reserveRelease(
            CompletableFuture<Void> result) {
        checkActive(result);
        if (releaseEvent == null) releaseEvent = effects.reserveEvent(reuseWorlds);
        return releaseEvent;
    }

    private CompletionStage<Void> global(
            CompletableFuture<Void> result, Supplier<CompletionStage<Void>> action) {
        checkActive(result);
        return effects.global(
                () -> {
                    checkActive(result);
                    return action.get();
                });
    }

    private CompletionStage<Void> acknowledge(CompletableFuture<Void> result, MatchEvent event) {
        if (reuseWorlds) return effects.publish(event);
        return effects.stage(event)
                .thenCompose(ignored -> global(result, this::promote))
                .thenCompose(ignored -> global(result, () -> effects.publish(event)));
    }

    private synchronized CompletionStage<Void> promote() {
        if (promotion == null || promotion.toCompletableFuture().isCompletedExceptionally())
            promotion = effects.resetWorlds();
        return promotion;
    }

    private synchronized void checkActive(CompletableFuture<Void> result) {
        if (closed || attempt != result || result.isDone())
            throw new IllegalStateException("Bingo release is no longer active");
    }

    public synchronized boolean released() {
        return attempt != null && attempt.isDone() && !attempt.isCompletedExceptionally();
    }

    @Override
    public void close() {
        CompletableFuture<Void> pending;
        synchronized (this) {
            closed = true;
            pending = attempt;
        }
        if (pending != null && !pending.isDone())
            pending.completeExceptionally(new IllegalStateException("Bingo release closed"));
    }
}
