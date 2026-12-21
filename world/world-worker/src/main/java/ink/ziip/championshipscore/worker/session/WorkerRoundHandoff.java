package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.worker.routing.WorkerDeparture;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class WorkerRoundHandoff {

    private final WorkerMatchSession previous;
    private final WorkerMatchSession next;
    private final CompletableFuture<Boolean> completion = new CompletableFuture<>();
    private final CompletableFuture<Void> cleanup = new CompletableFuture<>();
    private volatile boolean cancelled;

    public WorkerRoundHandoff(WorkerMatchSession previous, WorkerMatchSession next) {
        this.previous = previous;
        this.next = next;
    }

    WorkerMatchSession previous() {
        return previous;
    }

    WorkerMatchSession next() {
        return next;
    }

    boolean matches(MatchCommand command) {
        return matches(previous, command) || matches(next, command);
    }

    private static boolean matches(WorkerMatchSession session, MatchCommand command) {
        return session.matchId().equals(command.matchId()) && session.epoch() == command.epoch();
    }

    boolean retain(UUID id) {
        return previous.participant(id) != null && next.participant(id) != null;
    }

    boolean cancelled() {
        return cancelled;
    }

    CompletionStage<Boolean> cancel() {
        cancelled = true;
        // Retire the handoff wait now. The former owner still has to complete a real release.
        cleanup.complete(null);
        return completion;
    }

    CompletionStage<Boolean> start(
            PlatformScheduler scheduler,
            java.util.function.Function<Throwable, CompletionStage<Boolean>> commit) {
        CompletableFuture.completedFuture(null)
                .thenCompose(
                        ignored -> previous.departure().handoff(next.manifest(), this::checkActive))
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure == null) cleanup.complete(null);
                            else cleanup.completeExceptionally(failure);
                        });
        cleanup.orTimeout(WorkerDeparture.CLEANUP_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
                .handle((ignored, failure) -> scheduler.supplyGlobal(() -> commit.apply(failure)))
                .thenCompose(stage -> stage)
                .thenCompose(stage -> stage)
                .whenComplete(
                        (accepted, error) -> {
                            if (error == null) completion.complete(accepted);
                            else completion.completeExceptionally(error);
                        });
        return completion;
    }

    private void checkActive() {
        if (cleanup.isDone()) throw new IllegalStateException("Bingo round handoff expired");
    }
}
