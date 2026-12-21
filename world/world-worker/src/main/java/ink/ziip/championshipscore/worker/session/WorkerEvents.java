package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.worker.storage.DurableEventOutbox;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

/**
 * Sequence allocation and enqueue are indivisible. A release reserves its identity before
 * journaling.
 */
public final class WorkerEvents {
    private final MatchManifest manifest;
    private final DurableEventOutbox events;
    private long eventSeq;
    private boolean sealed;

    public WorkerEvents(MatchManifest manifest, DurableEventOutbox events) {
        this.manifest = manifest;
        this.events = events;
    }

    public synchronized void completion(
            ink.ziip.championshipscore.protocol.bingo.CompletionObservation observation) {
        if (sealed) return;
        var event = MatchMessages.taskCompleted(observation, eventSeq + 1, Clock.systemUTC());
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

    public synchronized CompletionStage<MatchEvent> handoff(MatchManifest next) {
        if (sealed) throw new IllegalStateException("Match release is already reserved");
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
    public synchronized CompletionStage<MatchEvent> reserveRelease(boolean reuse) {
        if (sealed) throw new IllegalStateException("Match release is already reserved");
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
                                Clock.systemUTC())
                        .withSlot(manifest.slotId());
        eventSeq = event.seq();
        return event;
    }

    public synchronized CompletionStage<MatchEvent> emit(
            MatchEventType type, Map<String, String> attributes) {
        if (sealed)
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Match event stream is sealed"));
        MatchEvent event = reserve(type, attributes);
        return enqueue(event);
    }

    private CompletionStage<MatchEvent> enqueue(MatchEvent event) {
        events.publishEvent(event);
        return events.staged(manifest.matchId(), manifest.epoch()).thenApply(ignored -> event);
    }
}
