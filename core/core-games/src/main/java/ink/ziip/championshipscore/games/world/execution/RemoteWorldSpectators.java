package ink.ziip.championshipscore.games.world.execution;

import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * One desired Worker admission per viewer. Core's SpectatorManager still owns the viewer session. A
 * removal is a tombstone until this match closes, so that a delayed leave, reply or proxy request
 * cannot displace a newer admission.
 */
final class RemoteWorldSpectators {
    private record Change(
            long revision, MatchCommand command, UUID leaveId, CompletableFuture<Boolean> ack) {
        boolean adding() {
            return command.type() == MatchCommandType.ADD_SPECTATOR;
        }
    }

    private final MatchManifest manifest;
    private final Set<UUID> frozen = new HashSet<>();
    private final Map<UUID, Change> latest = new HashMap<>();
    private final Function<MatchCommand, CompletionStage<?>> publish;
    private final CompletableFuture<Boolean> ready = new CompletableFuture<>();
    private boolean closed;

    RemoteWorldSpectators(
            MatchManifest manifest, Function<MatchCommand, CompletionStage<?>> publish) {
        this.manifest = manifest;
        this.publish = publish;
        for (var participant : manifest.participants())
            if (participant.role() == ParticipantRole.SPECTATOR) frozen.add(participant.uuid());
    }

    void ready() {
        ready.complete(true);
    }

    synchronized boolean spectator(UUID id) {
        var change = latest.get(id);
        return change == null ? frozen.contains(id) : change.adding();
    }

    synchronized boolean dynamic(UUID id) {
        var change = latest.get(id);
        return change != null && change.adding();
    }

    synchronized boolean removed(UUID id) {
        var change = latest.get(id);
        return change != null && !change.adding();
    }

    CompletionStage<Boolean> add(
            UUID id,
            String name,
            double points,
            Function<BooleanSupplier, CompletionStage<Boolean>> route) {
        Change change;
        synchronized (this) {
            if (closed) return CompletableFuture.completedFuture(false);
            change =
                    replace(
                            id,
                            MatchCommandType.ADD_SPECTATOR,
                            null,
                            Map.of("username", name, "points", Double.toString(points)));
        }
        return send(id, change)
                .thenCompose(
                        accepted ->
                                accepted && current(id, change)
                                        ? route.apply(() -> current(id, change))
                                        : CompletableFuture.completedFuture(false));
    }

    CompletionStage<Boolean> remove(UUID id) {
        Change change;
        synchronized (this) {
            if (closed) return CompletableFuture.completedFuture(true);
            if (!spectator(id)) {
                var previous = latest.get(id);
                if (previous == null) return CompletableFuture.completedFuture(true);
                // Keep the local tombstone while a failed delivery gets a fresh revision.
                var ack = previous.ack();
                if (!ack.isCompletedExceptionally() && (previous.leaveId() == null || ack.isDone()))
                    return ack.copy();
            }
            change = replace(id, MatchCommandType.REMOVE_SPECTATOR, null, Map.of());
        }
        return send(id, change);
    }

    /** The ordered event reader cannot wait for an ack on the same stream. */
    CompletionStage<Boolean> leave(MatchEvent event, UUID id, Runnable clear) {
        Change change;
        synchronized (this) {
            if (closed) return CompletableFuture.completedFuture(true);
            var previous = latest.get(id);
            if (previous != null && event.messageId().equals(previous.leaveId())) {
                change = previous;
            } else {
                long expected = previous == null ? 0 : previous.revision();
                if (!spectator(id)
                        || !Long.toString(expected).equals(event.attributes().get("revision")))
                    return CompletableFuture.completedFuture(true);
                change =
                        replace(id, MatchCommandType.REMOVE_SPECTATOR, event.messageId(), Map.of());
            }
        }
        clear.run();
        if (!current(id, change)) return CompletableFuture.completedFuture(true);
        return publish.apply(change.command()).thenApply(ignored -> true);
    }

    private synchronized boolean current(UUID id, Change change) {
        return !closed && latest.get(id) == change;
    }

    private Change replace(
            UUID id, MatchCommandType type, UUID leaveId, Map<String, String> fields) {
        var previous = latest.get(id);
        long revision = previous == null ? 1 : previous.revision() + 1;
        var attributes = new HashMap<>(fields);
        attributes.put("playerId", id.toString());
        attributes.put("revision", Long.toString(revision));
        var command =
                MatchMessages.command(
                        manifest.matchId(), manifest.epoch(), type, attributes, Clock.systemUTC());
        var change = new Change(revision, command, leaveId, new CompletableFuture<>());
        latest.put(id, change);
        if (previous != null) previous.ack().complete(false);
        return change;
    }

    private CompletionStage<Boolean> send(UUID id, Change change) {
        return ready.thenCompose(
                open -> {
                    if (!open || !current(id, change))
                        return CompletableFuture.completedFuture(false);
                    var ack = change.ack().orTimeout(10, TimeUnit.SECONDS);
                    try {
                        publish.apply(change.command())
                                .whenComplete(
                                        (ignored, failure) -> {
                                            if (failure != null) ack.completeExceptionally(failure);
                                        });
                    } catch (RuntimeException failure) {
                        ack.completeExceptionally(failure);
                    }
                    return ack;
                });
    }

    boolean acknowledge(MatchEvent event) {
        var id = UUID.fromString(event.attributes().get("playerId"));
        Change change;
        synchronized (this) {
            change = latest.get(id);
        }
        if (change != null
                && change.adding() == (event.type() == MatchEventType.SPECTATOR_ADDED)
                && change.command()
                        .messageId()
                        .toString()
                        .equals(event.attributes().get("commandId"))) change.ack().complete(true);
        return true;
    }

    void close() {
        List<Change> pending;
        synchronized (this) {
            closed = true;
            pending = List.copyOf(latest.values());
        }
        ready.complete(false);
        pending.forEach(change -> change.ack().complete(false));
    }
}
