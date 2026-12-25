package ink.ziip.championshipscore.core.game.world;

import ink.ziip.championshipscore.core.database.world.RemoteWorldStore;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.model.MatchMessages;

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

    // The legacy game adapter checks failedCommit() before calling receive(). Scope
    // that check to this exact receipt, never reopening the slot to gameplay events.
    private record Cleanup(MatchEvent event, Supplier<CompletionStage<Void>> reconcile) {}

    private static final ScopedValue<Cleanup> CLEANUP = ScopedValue.newInstance();

    static <T> T dispatch(
            MatchEvent event, Supplier<CompletionStage<Void>> reconcile, Supplier<T> handler) {
        if (!terminal(event)) return handler.get();
        return ScopedValue.where(CLEANUP, new Cleanup(event, reconcile)).call(handler::get);
    }

    private static boolean terminal(MatchEvent event) {
        return event.type() == MatchEventType.ABORTED
                || event.type() == MatchEventType.RELEASED && MatchMessages.validRelease(event);
    }

    private Delivery current;
    private MatchEvent failed;
    private long committed;

    public static final class Delivery {
        private final MatchEvent event;
        private final CompletableFuture<Boolean> result = new CompletableFuture<>();
        private boolean persisting;
        private Cleanup cleanup;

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
            if (current != null && current.event.equals(event) && !current.result.isDone())
                return current.result();
            boolean recover = canRecover(event);
            if (recover && current != null && current.result.isCompletedExceptionally())
                current = null;
            if (!recover && (failed != null && current == null || event.seq() != committed + 1))
                return CompletableFuture.completedFuture(false);
            if (current != null)
                return current.event.messageId().equals(event.messageId())
                                && current.event.type() == event.type()
                                && current.event.attributes().equals(event.attributes())
                        ? current.result()
                        : CompletableFuture.completedFuture(false);
            current = pending = new Delivery(event);
            if (recover && CLEANUP.isBound() && CLEANUP.get().event() == event)
                pending.cleanup = CLEANUP.get();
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
        // Only after the owning match has accepted the terminal event. The normal
        // idempotent write must also run to confirm release to the live match.
        var cleanup = delivery.cleanup;
        attempt(
                delivery,
                cleanup == null
                        ? write
                        : () -> cleanup.reconcile().get().thenCompose(ignored -> write.get()),
                active,
                0);
    }

    public synchronized boolean failedCommit() {
        return current != null
                && current.persisting
                && current.result.isCompletedExceptionally()
                && !(CLEANUP.isBound() && canRecover(CLEANUP.get().event()));
    }

    private boolean canRecover(MatchEvent event) {
        return failed != null
                && terminal(event)
                && (event.seq() > failed.seq() || event.equals(failed))
                && event.matchId().equals(failed.matchId())
                && event.epoch() == failed.epoch()
                && event.slotId().equals(failed.slotId())
                && event.gameType() == failed.gameType();
    }

    private void fail(Delivery delivery, Throwable failure) {
        synchronized (this) {
            failed = delivery.event;
        }
        delivery.result.completeExceptionally(failure);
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
                                    failed = null;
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
                                fail(delivery, failure);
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
                                                else fail(delivery, failure);
                                            });
                        });
    }
}
