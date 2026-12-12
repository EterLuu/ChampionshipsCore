package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchCommand;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

final class WorkerRoundHandoff {

    private final WorkerMatchSession previous;
    private final WorkerMatchSession next;
    private final CompletableFuture<Boolean> completion = new CompletableFuture<>();
    private volatile boolean cancelled;

    WorkerRoundHandoff(WorkerMatchSession previous, WorkerMatchSession next) {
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
        return completion;
    }

    CompletionStage<Boolean> start(
            PlatformScheduler scheduler,
            java.util.function.Function<Throwable, CompletionStage<Boolean>> commit) {
        CompletableFuture.completedFuture(null)
                .thenCompose(ignored -> previous.departure().handoff(next.manifest()))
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
}
