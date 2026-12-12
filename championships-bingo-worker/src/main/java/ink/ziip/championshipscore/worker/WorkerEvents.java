package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchMessages;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

/**
 * Sequence allocation and enqueue are indivisible. A TEST release reserves its identity before
 * journaling.
 */
final class WorkerEvents {
    private final MatchManifest manifest;
    private final DurableEventOutbox events;
    private long eventSeq;

    WorkerEvents(MatchManifest manifest, DurableEventOutbox events) {
        this.manifest = manifest;
        this.events = events;
    }

    synchronized void completion(WorkerBoard.Completion completion) {
        var event =
                MatchMessages.taskCompleted(
                        completion.decision().observation(), ++eventSeq, Clock.systemUTC());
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

    synchronized MatchEvent reserve(MatchEventType type, Map<String, String> attributes) {
        return MatchMessages.event(
                manifest.matchId(),
                manifest.epoch(),
                ++eventSeq,
                type,
                attributes,
                Clock.systemUTC());
    }

    synchronized CompletionStage<MatchEvent> emit(
            MatchEventType type, Map<String, String> attributes) {
        MatchEvent event = reserve(type, attributes);
        return events.publishEvent(event).thenApply(ignored -> event);
    }
}
