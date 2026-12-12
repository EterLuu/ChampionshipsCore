package ink.ziip.championshipscore.api.game.bingo.execution;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.database.bingo.RemoteBingoStore;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchMessages;
import ink.ziip.championshipscore.protocol.transport.DeliveryDisposition;
import ink.ziip.championshipscore.protocol.transport.MatchInboundMessage;
import ink.ziip.championshipscore.redis.RedisMatchConsumer;

import org.jetbrains.annotations.Nullable;

import java.sql.SQLException;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.logging.Level;

/**
 * A consumer generation owns exactly the reservations recovered before it starts reading events.
 */
final class RemoteBingoRecovery implements AutoCloseable {
    private final ChampionshipsCore plugin;
    private final RemoteBingoStore store;
    private final Map<UUID, RemoteBingoStore.Outstanding> orphans = new ConcurrentHashMap<>();
    private final Set<UUID> sending = ConcurrentHashMap.newKeySet();
    private RedisMatchConsumer consumer;
    private volatile boolean closed;

    RemoteBingoRecovery(ChampionshipsCore plugin, RemoteBingoStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    /** A Core switched to LOCAL opens an event stream only for its unfinished reservations. */
    CompletionStage<Void> start(
            @Nullable String workerId,
            Function<MatchInboundMessage.Event, CompletionStage<DeliveryDisposition>> handler) {
        return plugin.getDatabaseManager()
                .query(
                        () -> {
                            try {
                                return store.outstandingMatches();
                            } catch (SQLException failure) {
                                throw new CompletionException(failure);
                            }
                        })
                .thenCompose(
                        records -> {
                            for (var record : records) orphans.put(record.matchId(), record);
                            if (workerId == null && records.isEmpty())
                                return CompletableFuture.completedFuture(null);
                            return subscribe(
                                    workerId != null ? workerId : records.getFirst().workerId(),
                                    handler);
                        })
                .thenRun(this::retry);
    }

    private synchronized CompletionStage<Void> subscribe(
            String workerId,
            Function<MatchInboundMessage.Event, CompletionStage<DeliveryDisposition>> handler) {
        if (closed) return CompletableFuture.failedFuture(new CancellationException());
        // Command streams are per Worker, but events have one group and consumer per Core.
        consumer =
                plugin.getRedisManager()
                        .createMatchEventConsumer(
                                workerId,
                                delivery -> {
                                    if (closed)
                                        return CompletableFuture.completedFuture(
                                                DeliveryDisposition.RETRY);
                                    if (!(delivery.payload()
                                            instanceof MatchInboundMessage.Event envelope))
                                        return CompletableFuture.completedFuture(
                                                DeliveryDisposition.DEAD_LETTER);
                                    var orphan = orphans.get(envelope.matchId());
                                    if (orphan == null || orphan.epoch() != envelope.epoch())
                                        return handler.apply(envelope);
                                    if (!orphan.workerId().equals(envelope.workerId()))
                                        return CompletableFuture.completedFuture(
                                                DeliveryDisposition.DEAD_LETTER);
                                    return receive(orphan, envelope.event());
                                },
                                error ->
                                        plugin.getLogger()
                                                .log(
                                                        Level.SEVERE,
                                                        "Remote Bingo event consumer failure",
                                                        error));
        return consumer.start();
    }

    private CompletionStage<DeliveryDisposition> receive(
            RemoteBingoStore.Outstanding orphan, MatchEvent event) {
        // The prior process no longer has a GameRun. Its gameplay cannot be resumed.
        if (!MatchMessages.validRelease(event))
            return CompletableFuture.completedFuture(DeliveryDisposition.ACK);
        return plugin.getDatabaseManager()
                .query(
                        () -> {
                            try {
                                if (!store.reconcileRelease(event))
                                    return DeliveryDisposition.RETRY;
                                orphans.remove(orphan.matchId(), orphan);
                                return DeliveryDisposition.ACK;
                            } catch (SQLException failure) {
                                throw new CompletionException(failure);
                            }
                        });
    }

    Set<String> outstandingWorkers() {
        Set<String> workers = new HashSet<>();
        for (var record : orphans.values()) workers.add(record.workerId());
        return workers;
    }

    boolean available(String workerId) {
        return !closed && orphans.values().stream().noneMatch(o -> o.workerId().equals(workerId));
    }

    void retry() {
        if (closed) return;
        for (var orphan : orphans.values()) {
            if (!sending.add(orphan.matchId())) continue;
            var command =
                    MatchMessages.command(
                            orphan.matchId(),
                            orphan.epoch(),
                            MatchCommandType.ABORT,
                            Map.of("reason", "core-restart", "workerId", orphan.workerId()),
                            Clock.systemUTC());
            CompletableFuture.completedFuture(null)
                    .thenCompose(
                            ignored ->
                                    plugin.getRedisManager()
                                            .matchTransport(orphan.workerId())
                                            .publishCommand(command))
                    .whenComplete(
                            (receipt, failure) -> {
                                sending.remove(orphan.matchId());
                                if (failure != null && !closed)
                                    plugin.getLogger()
                                            .log(
                                                    Level.WARNING,
                                                    "Bingo recovery awaiting release of "
                                                            + orphan.matchId(),
                                                    failure);
                            });
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (consumer != null) plugin.getRedisManager().releaseMatchConsumer(consumer);
        consumer = null;
    }
}
