package ink.ziip.championshipscore.api.game.bingo.execution;

import ink.ziip.championshipscore.protocol.MatchEvent;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * One outstanding event per match. Keep the result of the game operation while its database
 * transaction is uncertain. Retries only write the same inbox row and never reapply points.
 */
final class RemoteBingoInbox {
    private static final Logger LOG = Logger.getLogger(RemoteBingoInbox.class.getName());
    private Delivery current;
    private long committed;

    static final class Delivery {
        private final MatchEvent event;
        private final CompletableFuture<Boolean> result = new CompletableFuture<>();
        private boolean persisting;

        private Delivery(MatchEvent event) {
            this.event = event;
        }

        MatchEvent event() {
            return event;
        }

        CompletionStage<Boolean> result() {
            return result.minimalCompletionStage();
        }
    }

    CompletionStage<Boolean> receive(
            MatchEvent event, java.util.function.Consumer<Delivery> apply) {
        Delivery pending;
        synchronized (this) {
            if (event.seq() <= committed) return CompletableFuture.completedFuture(true);
            if (event.seq() != committed + 1) return CompletableFuture.completedFuture(false);
            if (current != null)
                return current.event.messageId().equals(event.messageId())
                                && current.event.type() == event.type()
                                && current.event.attributes().equals(event.attributes())
                        ? current.result()
                        : CompletableFuture.completedFuture(false);
            current = pending = new Delivery(event);
        }
        try {
            apply.accept(pending);
        } catch (RuntimeException failure) {
            reject(pending, failure);
        }
        return pending.result();
    }

    synchronized Delivery applying() {
        return current == null || current.persisting ? null : current;
    }

    void reject(Delivery delivery, Throwable failure) {
        synchronized (this) {
            if (applying() != delivery) return;
            current = null;
        }
        if (failure == null) delivery.result.complete(false);
        else delivery.result.completeExceptionally(failure);
    }

    void persist(Delivery delivery, Supplier<CompletionStage<Void>> write, BooleanSupplier active) {
        synchronized (this) {
            if (applying() != delivery) return;
            delivery.persisting = true;
        }
        attempt(delivery, write, active, 0);
    }

    synchronized boolean failedCommit() {
        return current != null && current.persisting && current.result.isCompletedExceptionally();
    }

    private static boolean retryable(Throwable failure) {
        while (failure instanceof java.util.concurrent.CompletionException
                && failure.getCause() != null) failure = failure.getCause();
        // A connection can be replaced. Retrying an ownership or sequence conflict cannot
        // make this operation valid and would block the shared event stream forever.
        return failure instanceof java.sql.SQLException
                && (!(failure instanceof java.sql.SQLNonTransientException)
                        || failure instanceof java.sql.SQLNonTransientConnectionException);
    }

    private void attempt(
            Delivery delivery,
            Supplier<CompletionStage<Void>> write,
            BooleanSupplier active,
            int failures) {
        CompletableFuture.completedFuture(null)
                .thenCompose(ignored -> write.get())
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure == null) {
                                synchronized (this) {
                                    committed = delivery.event.seq();
                                    current = null;
                                }
                                delivery.result.complete(true);
                            } else if (!active.getAsBoolean() || !retryable(failure)) {
                                // Retain the failed operation. This match must recover from the
                                // durable ledger; it must not reapply gameplay on redelivery.
                                LOG.log(
                                        Level.SEVERE,
                                        "Bingo inbox commit stopped " + delivery.event.messageId(),
                                        failure);
                                delivery.result.completeExceptionally(failure);
                            } else {
                                if (failures == 0 || failures % 12 == 0)
                                    LOG.log(
                                            Level.WARNING,
                                            "Retrying pending Bingo inbox commit "
                                                    + delivery.event.messageId(),
                                            failure);
                                CompletableFuture.delayedExecutor(
                                                Math.min(5000L, 100L << Math.min(failures, 6)),
                                                TimeUnit.MILLISECONDS)
                                        .execute(
                                                () ->
                                                        attempt(
                                                                delivery,
                                                                write,
                                                                active,
                                                                failures + 1));
                            }
                        });
    }
}
