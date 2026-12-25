package ink.ziip.championshipscore.core.game.world;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.database.world.RemoteWorldStore;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.transport.DeliveryDisposition;
import ink.ziip.championshipscore.protocol.transport.MatchInboundMessage;
import ink.ziip.championshipscore.redis.RedisFailureLog;
import ink.ziip.championshipscore.redis.RedisMatchConsumer;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation.Key;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation.Route;

import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.logging.Level;

/**
 * A consumer generation owns exactly the reservations recovered before it starts reading events.
 */
public final class RemoteWorldRecovery implements AutoCloseable {
    private final RuntimePlugin plugin;
    private final RemoteWorldStore store;
    private final Map<Key, RemoteWorldReservation> orphans = new ConcurrentHashMap<>();
    private final Set<Key> sending = ConcurrentHashMap.newKeySet();
    private final Map<Route, RedisMatchConsumer> consumers = new HashMap<>();
    private volatile boolean closed;

    public RemoteWorldRecovery(RuntimePlugin plugin, RemoteWorldStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    /** A Core switched to LOCAL opens an event stream only for its unfinished reservations. */
    public CompletionStage<Void> start(
            @Nullable String workerId,
            Function<MatchInboundMessage.Event, CompletionStage<DeliveryDisposition>> handler) {
        return plugin.getDatabaseManager()
                .submit(store::outstandingMatches)
                .thenCompose(
                        records -> {
                            return CompletableFuture.allOf(
                                    restoreRoutes(workerId, records).stream()
                                            .map(
                                                    route ->
                                                            subscribe(route, handler)
                                                                    .toCompletableFuture())
                                            .toArray(CompletableFuture[]::new));
                        })
                .thenRun(this::retry);
    }

    Set<Route> restoreRoutes(
            @Nullable String workerId, Collection<RemoteWorldReservation> records) {
        var routes = new LinkedHashSet<Route>();
        if (workerId != null)
            for (var game : GameType.values()) routes.add(new Route(workerId, game.slotId()));
        for (var record : records) {
            orphans.put(record.key(), record);
            routes.add(record.route());
        }
        return Set.copyOf(routes);
    }

    private synchronized CompletionStage<Void> subscribe(
            Route route,
            Function<MatchInboundMessage.Event, CompletionStage<DeliveryDisposition>> handler) {
        if (closed) return CompletableFuture.failedFuture(new CancellationException());
        var consumer =
                plugin.getRedisManager()
                        .createMatchEventConsumer(
                                route.workerId(),
                                route.slotId(),
                                delivery -> {
                                    if (closed)
                                        return CompletableFuture.completedFuture(
                                                DeliveryDisposition.RETRY);
                                    if (!(delivery.payload()
                                            instanceof MatchInboundMessage.Event envelope))
                                        return CompletableFuture.completedFuture(
                                                DeliveryDisposition.DEAD_LETTER);
                                    var orphan =
                                            orphans.get(
                                                    new Key(envelope.matchId(), envelope.epoch()));
                                    if (orphan == null) {
                                        var event = envelope.event();
                                        return RemoteWorldInbox.dispatch(
                                                event,
                                                () ->
                                                        plugin.getDatabaseManager()
                                                                .submit(
                                                                        () -> {
                                                                            if (!store
                                                                                    .reconcileTerminal(
                                                                                            event))
                                                                                throw new java.sql
                                                                                        .SQLNonTransientException(
                                                                                        "Rejected"
                                                                                            + " terminal"
                                                                                            + " reconciliation");
                                                                            return null;
                                                                        }),
                                                () -> handler.apply(envelope));
                                    }
                                    if (!orphan.route().equals(route))
                                        return CompletableFuture.completedFuture(
                                                DeliveryDisposition.DEAD_LETTER);
                                    return receive(orphan, envelope.event());
                                },
                                new RedisFailureLog(
                                        plugin.getLogger(),
                                        "Remote world event consumer " + route));
        consumers.put(route, consumer);
        return consumer.start();
    }

    private CompletionStage<DeliveryDisposition> receive(
            RemoteWorldReservation orphan, MatchEvent event) {
        // The prior process no longer has a GameRun. Its gameplay cannot be resumed.
        if (!MatchMessages.validRelease(event))
            return CompletableFuture.completedFuture(DeliveryDisposition.ACK);
        return plugin.getDatabaseManager()
                .submit(
                        () -> {
                            if (!store.reconcileRelease(event)) return DeliveryDisposition.RETRY;
                            orphans.remove(orphan.key(), orphan);
                            return DeliveryDisposition.ACK;
                        });
    }

    public Set<String> outstandingWorkers() {
        Set<String> workers = new HashSet<>();
        for (var record : orphans.values()) workers.add(record.workerId());
        return workers;
    }

    public boolean available(String workerId, String slotId) {
        var requested = new Route(workerId, slotId);
        return !closed
                && orphans.values().stream().noneMatch(orphan -> requested.equals(orphan.route()));
    }

    /** Lobby routing must remain available until the final orphan on either slot has returned. */
    public boolean available(String workerId) {
        return !closed && orphans.values().stream().noneMatch(o -> o.workerId().equals(workerId));
    }

    public void retry() {
        if (closed) return;
        for (var orphan : orphans.values()) {
            if (!sending.add(orphan.key())) continue;
            CompletableFuture.completedFuture(null)
                    .thenCompose(
                            ignored ->
                                    plugin.getRedisManager()
                                            .matchTransport(orphan.workerId())
                                            .publishCommand(
                                                    orphan.abortCommand(
                                                            "core-restart",
                                                            plugin.getTestSessionManager())))
                    .whenComplete(
                            (receipt, failure) -> {
                                sending.remove(orphan.key());
                                if (failure != null && !closed)
                                    plugin.getLogger()
                                            .log(
                                                    Level.WARNING,
                                                    "World game recovery awaiting release of "
                                                            + orphan.key(),
                                                    failure);
                            });
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        for (var consumer : consumers.values())
            plugin.getRedisManager().releaseMatchConsumer(consumer);
        consumers.clear();
    }
}
