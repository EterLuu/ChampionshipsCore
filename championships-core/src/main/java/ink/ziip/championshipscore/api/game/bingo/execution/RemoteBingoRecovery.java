package ink.ziip.championshipscore.api.game.bingo.execution;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.database.bingo.RemoteBingoStore;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchMessages;
import ink.ziip.championshipscore.protocol.transport.DeliveryDisposition;
import ink.ziip.championshipscore.protocol.transport.DeliveryHandler;
import ink.ziip.championshipscore.protocol.transport.MatchInboundMessage;
import ink.ziip.championshipscore.redis.RedisMatchConsumer;

import java.sql.SQLException;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;

/**
 * A consumer generation owns exactly the reservations recovered before it starts reading events.
 */
final class RemoteBingoRecovery implements AutoCloseable {
    private final ChampionshipsCore plugin;
    private final RemoteBingoStore store;
    private final Map<UUID, RemoteBingoStore.Outstanding> orphans = new ConcurrentHashMap<>();
    private final Set<UUID> sending = ConcurrentHashMap.newKeySet();
    private final List<RedisMatchConsumer> consumers = new ArrayList<>();
    private volatile boolean closed;

    RemoteBingoRecovery(ChampionshipsCore plugin, RemoteBingoStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    CompletionStage<Void> start(String workerId, DeliveryHandler<MatchInboundMessage> handler) {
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
                            Set<String> workers = new LinkedHashSet<>();
                            workers.add(workerId);
                            for (var record : records) {
                                workers.add(record.workerId());
                                orphans.put(record.matchId(), record);
                            }
                            return subscribe(workers, handler);
                        })
                .thenRun(this::retry);
    }

    private synchronized CompletionStage<Void> subscribe(
            Set<String> workers, DeliveryHandler<MatchInboundMessage> handler) {
        if (closed) return CompletableFuture.failedFuture(new CancellationException());
        List<CompletableFuture<Void>> started = new ArrayList<>();
        for (var id : workers) {
            var consumer =
                    plugin.getRedisManager()
                            .createMatchEventConsumer(
                                    id,
                                    delivery -> {
                                        if (closed)
                                            return CompletableFuture.completedFuture(
                                                    DeliveryDisposition.RETRY);
                                        if (delivery.payload()
                                                instanceof MatchInboundMessage.Event envelope) {
                                            var orphan = orphans.get(envelope.event().matchId());
                                            if (orphan != null
                                                    && orphan.epoch() == envelope.event().epoch()) {
                                                if (!orphan.workerId().equals(id))
                                                    return CompletableFuture.completedFuture(
                                                            DeliveryDisposition.DEAD_LETTER);
                                                return receive(orphan, envelope.event());
                                            }
                                        }
                                        return handler.handle(delivery);
                                    },
                                    error ->
                                            plugin.getLogger()
                                                    .log(
                                                            Level.SEVERE,
                                                            "Remote Bingo event consumer failure",
                                                            error));
            consumers.add(consumer);
            started.add(consumer.start().toCompletableFuture());
        }
        return CompletableFuture.allOf(started.toArray(CompletableFuture[]::new));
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
        for (var consumer : consumers) plugin.getRedisManager().releaseMatchConsumer(consumer);
        consumers.clear();
    }
}
