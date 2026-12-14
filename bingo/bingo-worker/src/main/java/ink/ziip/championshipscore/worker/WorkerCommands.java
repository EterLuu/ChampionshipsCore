package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.*;
import ink.ziip.championshipscore.protocol.transport.DeliveryDisposition;
import ink.ziip.championshipscore.protocol.transport.InboundDelivery;
import ink.ziip.championshipscore.protocol.transport.MatchInboundMessage;
import ink.ziip.championshipscore.worker.WorkerMatchJournal.Claim;
import ink.ziip.championshipscore.worker.WorkerMatchJournal.Key;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Durable admission and command delivery. Only the registry can change the live world owner. */
final class WorkerCommands {
    private final WorkerConfig config;
    private final PlatformScheduler scheduler;
    private final WorkerMatchRegistry registry;
    private final DurableEventOutbox events;
    private final WorkerMatchJournal journal;
    private final Logger logger;

    private record WaitingManifest(MatchManifest value, long receivedAt) {}

    private static final class Admission {
        final CompletableFuture<Boolean> result = new CompletableFuture<>();
        volatile boolean cancelled;
    }

    private final ConcurrentMap<UUID, WaitingManifest> manifests = new ConcurrentHashMap<>();
    private final ConcurrentMap<Key, Admission> preparing = new ConcurrentHashMap<>();
    private volatile boolean closed;

    WorkerCommands(
            WorkerConfig config,
            PlatformScheduler scheduler,
            WorkerMatchRegistry registry,
            DurableEventOutbox events,
            WorkerMatchJournal journal,
            Logger logger) {
        this.config = config;
        this.scheduler = scheduler;
        this.registry = registry;
        this.events = events;
        this.journal = journal;
        this.logger = logger;
    }

    CompletionStage<DeliveryDisposition> handle(InboundDelivery<MatchInboundMessage> delivery) {
        var payload = delivery.payload();
        if (payload instanceof MatchInboundMessage.Event)
            return CompletableFuture.completedFuture(DeliveryDisposition.DEAD_LETTER);
        // Expire only the Redis delivery. A repeated PREPARE joins the original admission.
        var action =
                CompletableFuture.completedFuture(null)
                        .thenCompose(
                                ignored ->
                                        scheduler.supplyGlobal(
                                                () -> {
                                                    if (closed) return done(false);
                                                    if (payload
                                                            instanceof
                                                            MatchInboundMessage.Manifest envelope) {
                                                        acceptManifest(envelope.manifest());
                                                        return done(true);
                                                    }
                                                    return dispatch(
                                                            ((MatchInboundMessage.Command) payload)
                                                                    .command());
                                                }))
                        .thenCompose(stage -> stage);
        return disposition(action, 5, TimeUnit.SECONDS);
    }

    static CompletionStage<DeliveryDisposition> disposition(
            CompletionStage<Boolean> stage, long delay, TimeUnit unit) {
        return stage.toCompletableFuture()
                .copy()
                .completeOnTimeout(false, delay, unit)
                .thenApply(
                        success -> success ? DeliveryDisposition.ACK : DeliveryDisposition.RETRY);
    }

    void acceptManifest(MatchManifest manifest) {
        if (!config.workerId().equals(manifest.workerId()))
            throw new IllegalArgumentException("Manifest targets another worker");
        var active = registry.activeSession();
        if (active != null
                && active.matchId().equals(manifest.matchId())
                && active.epoch() >= manifest.epoch()) return;
        var now = System.nanoTime();
        long retention =
                Math.max(
                        TimeUnit.MINUTES.toNanos(2),
                        config.consumer()
                                .reclaimIdle()
                                .multipliedBy(config.consumer().maxDeliveries())
                                .toNanos());
        manifests.values().removeIf(wait -> now - wait.receivedAt() >= retention);
        var known = manifests.get(manifest.matchId());
        if (known != null && manifest.epoch() < known.value().epoch()) return;
        if (known != null
                && manifest.epoch() == known.value().epoch()
                && !known.value().equals(manifest))
            throw new IllegalArgumentException("Bingo manifest changed without a new epoch");
        manifests.put(manifest.matchId(), new WaitingManifest(manifest, now));
    }

    CompletionStage<Boolean> dispatch(MatchCommand command) {
        if (closed) return done(false);
        Key key = Key.of(command);
        if (registry.cancelsHandoff(command)) return done(true);
        var session = registry.activeSession();
        boolean current =
                session != null
                        && session.matchId().equals(key.matchId())
                        && session.epoch() == key.epoch();
        if (command.type() == MatchCommandType.SHUTDOWN_WHEN_IDLE)
            return done(session == null || session.readyForReplacement());
        if (current
                && command.type() != MatchCommandType.PREPARE
                && !session.readyForReplacement()) {
            if (command.type() == MatchCommandType.ABORT)
                return session.abort(
                        command.attributes().getOrDefault("reason", "core-abort"),
                        players(command.attributes().get("disconnectPlayers")));
            if (session.state().terminal()) return done(true);
            return apply(session, command);
        }
        if (command.type() != MatchCommandType.PREPARE && command.type() != MatchCommandType.ABORT)
            return settled(key).thenApply(receipt -> receipt != null);
        var inflight = preparing.get(key);
        if (inflight != null) {
            if (command.type() == MatchCommandType.ABORT) inflight.cancelled = true;
            return inflight.result;
        }
        if (current && command.type() == MatchCommandType.PREPARE) return done(true);
        var waiting = manifests.get(key.matchId());
        var request =
                waiting != null && waiting.value().epoch() == key.epoch() ? waiting.value() : null;
        boolean abort = command.type() == MatchCommandType.ABORT;
        if (request == null
                && (!abort || !config.workerId().equals(command.attributes().get("workerId"))))
            return settled(key).thenApply(Objects::nonNull);

        var admission = new Admission();
        preparing.put(key, admission);
        settled(key)
                .thenCompose(
                        receipt -> {
                            if (closed) return done(false);
                            if (receipt != null)
                                return abort
                                        ? events.publishEvent(receipt).thenApply(ignored -> true)
                                        : done(true);
                            return scheduler
                                    .supplyGlobal(() -> reserve(command, request, admission))
                                    .thenCompose(stage -> stage);
                        })
                .whenComplete(
                        (accepted, failure) -> {
                            if (failure == null && Boolean.TRUE.equals(accepted) && request != null)
                                manifests.remove(key.matchId(), waiting);
                            preparing.remove(key, admission);
                            if (failure == null) admission.result.complete(accepted);
                            else admission.result.completeExceptionally(failure);
                        });
        return admission.result;
    }

    void close() {
        closed = true;
        preparing.values().forEach(request -> request.result.complete(false));
        preparing.clear();
        manifests.clear();
    }

    private CompletionStage<MatchEvent> settled(Key key) {
        return CompletableFuture.supplyAsync(
                () -> {
                    try {
                        return journal.settled(key);
                    } catch (IOException failure) {
                        throw new UncheckedIOException(failure);
                    }
                });
    }

    private CompletionStage<Boolean> reserve(
            MatchCommand command, MatchManifest manifest, Admission admission) {
        if (closed) return done(false);
        Key key = Key.of(command);
        boolean abort = command.type() == MatchCommandType.ABORT || admission.cancelled;
        String refusal =
                abort
                        ? "cancelled-before-prepare"
                        : manifest.runMode().test() && !config.testEnabled()
                                ? "test-disabled"
                                : registry.refusal(manifest, command);
        WorkerMatchSession candidate = null;
        if (refusal == null) {
            try {
                candidate = registry.createSession(manifest, command);
            } catch (RuntimeException invalid) {
                logger.log(Level.WARNING, "Bingo manifest rejected before activation", invalid);
                refusal = "invalid-manifest";
            }
        }
        var next = candidate;
        var claim =
                new Claim(
                        key,
                        refusal == null ? registry.worldIds() : Map.of(),
                        config.allowWorldReuseWithoutReset(),
                        refusal == null ? "" : refusal);
        return CompletableFuture.runAsync(
                        () -> {
                            try {
                                if (!journal.claim(claim))
                                    throw new IOException(
                                            "Bingo claim requires recovery before admission: "
                                                    + key);
                            } catch (IOException failure) {
                                throw new UncheckedIOException(failure);
                            }
                        })
                .thenCompose(
                        ignored -> {
                            if (closed) return done(false);
                            if (next == null) return reject(key, claim.rejection());
                            return scheduler
                                    .supplyGlobal(
                                            () -> {
                                                if (closed) return done(false);
                                                if (admission.cancelled)
                                                    return reject(key, "cancelled-before-prepare");
                                                return registry.admit(next, command);
                                            })
                                    .thenCompose(stage -> stage);
                        });
    }

    CompletionStage<Boolean> reject(Key key, String reason) {
        var failed = key.event(1, MatchEventType.PREPARE_FAILED, "reason", reason);
        var released = key.event(2, MatchEventType.RELEASED, "worlds", "unclaimed");
        events.publishEvent(failed);
        events.publishEvent(released);
        return events.staged(key.matchId(), key.epoch()).thenApply(ignored -> true);
    }

    private CompletionStage<Boolean> apply(WorkerMatchSession session, MatchCommand command) {
        var attributes = command.attributes();
        return switch (command.type()) {
            case START_COMMIT -> session.startCommit();
            case FORCE_END -> session.finish("force-end");
            case REMOVE_PARTICIPANTS ->
                    session.removeParticipants(players(attributes.get("players")));
            case ADD_SPECTATOR, REMOVE_SPECTATOR -> session.spectatorCommand(command);
            default ->
                    throw new IllegalArgumentException(
                            "Unexpected Bingo command " + command.type());
        };
    }

    private static Set<UUID> players(String value) {
        if (value == null || value.isBlank()) return Set.of();
        Set<UUID> players = new LinkedHashSet<>();
        for (String token : value.split(",")) players.add(UUID.fromString(token));
        return Set.copyOf(players);
    }

    private static CompletionStage<Boolean> done(boolean result) {
        return CompletableFuture.completedFuture(result);
    }
}
