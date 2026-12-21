package ink.ziip.championshipscore.core.game.world;

import ink.ziip.championshipscore.core.database.world.RemoteWorldStore;
import ink.ziip.championshipscore.protocol.MatchEvent;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * One outstanding event per match. Keep the result of the game operation while its database
 * transaction is uncertain. Retries only write the same inbox row and never reapply points.
 */
public final class RemoteWorldInbox {
    private static final Logger LOG = Logger.getLogger(RemoteWorldInbox.class.getName());
    private Delivery current;
    private long committed;

    public static final class Delivery {
        private final MatchEvent event;
        private final CompletableFuture<Boolean> result = new CompletableFuture<>();
        private boolean persisting;

        private Delivery(MatchEvent event) {
            this.event = event;
        }

        public MatchEvent event() {
            return event;
        }

        public CompletionStage<Boolean> result() {
            return result.minimalCompletionStage();
        }
    }

    public CompletionStage<Boolean> receive(MatchEvent event, Consumer<Delivery> apply) {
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

    public synchronized Delivery applying() {
        return current == null || current.persisting ? null : current;
    }

    public void reject(Delivery delivery, Throwable failure) {
        synchronized (this) {
            if (applying() != delivery) return;
            current = null;
        }
        if (failure == null) delivery.result.complete(false);
        else delivery.result.completeExceptionally(failure);
    }

    public void persist(
            Delivery delivery, Supplier<CompletionStage<Void>> write, BooleanSupplier active) {
        synchronized (this) {
            if (applying() != delivery) return;
            delivery.persisting = true;
        }
        attempt(delivery, write, active, 0);
    }

    public synchronized boolean failedCommit() {
        return current != null && current.persisting && current.result.isCompletedExceptionally();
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
                                return;
                            }
                            if (!RemoteWorldStore.canRetryCommit(failure)
                                    || !active.getAsBoolean()) {
                                // Keep the failed delivery so a redelivery cannot reapply gameplay.
                                LOG.log(
                                        Level.SEVERE,
                                        "World game inbox commit stopped "
                                                + delivery.event.messageId(),
                                        failure);
                                delivery.result.completeExceptionally(failure);
                                return;
                            }
                            if (failures == 0 || failures % 12 == 0)
                                LOG.log(
                                        Level.WARNING,
                                        "Retrying pending world game inbox commit "
                                                + delivery.event.messageId(),
                                        failure);
                            long delay = Math.min(5000L, 100L << Math.min(failures, 6));
                            CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS)
                                    .execute(
                                            () -> {
                                                // Shutdown can retire this match during the
                                                // backoff.
                                                if (active.getAsBoolean())
                                                    attempt(delivery, write, active, failures + 1);
                                                else delivery.result.completeExceptionally(failure);
                                            });
                        });
    }
}
