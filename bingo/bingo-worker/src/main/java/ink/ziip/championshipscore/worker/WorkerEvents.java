package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchMessages;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

/**
 * Sequence allocation and enqueue are indivisible. A release reserves its identity before
 * journaling.
 */
final class WorkerEvents {
    private final MatchManifest manifest;
    private final DurableEventOutbox events;
    private long eventSeq;
    private boolean sealed;

    WorkerEvents(MatchManifest manifest, DurableEventOutbox events) {
        this.manifest = manifest;
        this.events = events;
    }

    synchronized void completion(WorkerBoard.Completion completion) {
        if (sealed) return;
        var event =
                MatchMessages.taskCompleted(
                        completion.decision().observation(), eventSeq + 1, Clock.systemUTC());
        eventSeq = event.seq();
        events.publishEvent(event)
                .exceptionally(
                        error -> {
                            java.util.logging.Logger.getLogger(WorkerEvents.class.getName())
                                    .log(
                                            Level.SEVERE,
                                            "Unable to publish Bingo completion "
                                                    + event.messageId(),
                                            error);
                            return null;
                        });
    }

    synchronized CompletionStage<MatchEvent> handoff(MatchManifest next) {
        if (sealed) throw new IllegalStateException("Bingo release is already reserved");
        var event =
                reserve(
                        MatchEventType.RELEASED,
                        Map.of(
                                "worlds",
                                "handoff",
                                "nextMatchId",
                                next.matchId().toString(),
                                "nextEpoch",
                                Long.toString(next.epoch())));
        sealed = true;
        return enqueue(event);
    }

    /** Freeze the sequence before waiting for all preceding events to reach disk. */
    synchronized CompletionStage<MatchEvent> reserveRelease(boolean reuse) {
        if (sealed) throw new IllegalStateException("Bingo release is already reserved");
        var release =
                reserve(MatchEventType.RELEASED, Map.of("worlds", reuse ? "reused" : "reset"));
        sealed = true;
        return events.staged(manifest.matchId(), manifest.epoch()).thenApply(ignored -> release);
    }

    private MatchEvent reserve(MatchEventType type, Map<String, String> attributes) {
        var event =
                MatchMessages.event(
                        manifest.matchId(),
                        manifest.epoch(),
                        eventSeq + 1,
                        type,
                        attributes,
                        Clock.systemUTC());
        eventSeq = event.seq();
        return event;
    }

    synchronized CompletionStage<MatchEvent> emit(
            MatchEventType type, Map<String, String> attributes) {
        if (sealed)
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Bingo event stream is sealed"));
        MatchEvent event = reserve(type, attributes);
        return enqueue(event);
    }

    private CompletionStage<MatchEvent> enqueue(MatchEvent event) {
        events.publishEvent(event);
        return events.staged(manifest.matchId(), manifest.epoch()).thenApply(ignored -> event);
    }
}
