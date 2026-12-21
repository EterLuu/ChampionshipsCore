package ink.ziip.championshipscore.worker.routing;

import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import net.kyori.adventure.text.Component;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** A proxy write is a request. Only absence from the backend confirms terminal departure. */
public final class WorkerReturnRouter implements AutoCloseable {
    private record Request(BooleanSupplier current, CompletableFuture<Void> retired) {}

    private static final long RETRY_PERIOD_TICKS = 20L;
    private final Plugin plugin;
    private final PlatformScheduler scheduler;
    private final PluginMessagePlayerRouter router;
    private final String returnServer;
    private final Supplier<CompletionStage<Boolean>> lobbyReady;
    private final Predicate<UUID> disconnectOnReturn;
    private final Map<UUID, Request> pending = new ConcurrentHashMap<>();
    private final Map<UUID, CompletableFuture<Void>> departures = new ConcurrentHashMap<>();
    private final ScheduledTask retryTask;
    private volatile boolean closed;
    private volatile boolean probing;
    private volatile String lastProbe = "pending";
    private long warnAt;

    public WorkerReturnRouter(
            Plugin plugin,
            PluginMessagePlayerRouter router,
            String returnServer,
            Supplier<CompletionStage<Boolean>> lobbyReady,
            Predicate<UUID> disconnectOnReturn) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.router = Objects.requireNonNull(router, "router");
        this.returnServer = Objects.requireNonNull(returnServer).trim();
        if (this.returnServer.isEmpty()) throw new IllegalArgumentException("Empty return server");
        this.lobbyReady = Objects.requireNonNull(lobbyReady);
        this.disconnectOnReturn = Objects.requireNonNull(disconnectOnReturn);
        this.scheduler = new PlatformScheduler(plugin);
        this.retryTask =
                scheduler.runGlobalTimer(
                        this::retryPending, RETRY_PERIOD_TICKS, RETRY_PERIOD_TICKS);
    }

    /** The request retires on disconnect or replacement, including a newer admission. */
    public CompletionStage<Void> request(UUID id, BooleanSupplier current) {
        if (!current.getAsBoolean()) return CompletableFuture.completedFuture(null);
        var request = new Request(current, new CompletableFuture<>());
        Request old;
        synchronized (this) {
            if (closed)
                return CompletableFuture.failedFuture(new IllegalStateException("Router closed"));
            old = pending.put(id, request);
        }
        if (old != null) old.retired().complete(null);
        return request.retired().minimalCompletionStage();
    }

    public void cancel(UUID id) {
        var previous = pending.remove(id);
        if (previous != null) previous.retired().complete(null);
    }

    public CompletionStage<Void> requestAndAwaitDeparture(UUID id) {
        return requestAndAwaitDeparture(id, () -> true);
    }

    synchronized CompletionStage<Void> requestAndAwaitDeparture(UUID id, BooleanSupplier current) {
        if (closed)
            return CompletableFuture.failedFuture(new IllegalStateException("Router closed"));
        var future = departures.computeIfAbsent(id, ignored -> new CompletableFuture<>());
        request(id, current)
                .thenRun(
                        () -> {
                            if (!current.getAsBoolean() && departures.remove(id, future))
                                future.complete(null);
                        });
        return future.minimalCompletionStage();
    }

    /** One read per batch. Resolve disconnects even while the lobby or Redis is offline. */
    public void retryPending() {
        if (closed) return;
        departures.forEach(
                (id, future) -> {
                    if (plugin.getServer().getPlayer(id) == null && departures.remove(id, future))
                        future.complete(null);
                });
        var batch = new HashMap<UUID, Request>();
        pending.forEach(
                (id, request) -> {
                    var player = plugin.getServer().getPlayer(id);
                    if (player == null || !player.isOnline() || !request.current().getAsBoolean()) {
                        if (pending.remove(id, request)) request.retired().complete(null);
                    } else if (disconnectOnReturn.test(id)) {
                        disconnect(player, id, request);
                    } else batch.put(id, request);
                });
        if (pending.isEmpty()) {
            warnAt = 0;
            return;
        }
        long started = System.nanoTime();
        if (warnAt == 0) warnAt = started + TimeUnit.SECONDS.toNanos(10);
        else if (started - warnAt >= 0) {
            plugin.getLogger()
                    .warning(
                            "Bingo returns pending="
                                    + pending.size()
                                    + " destination="
                                    + returnServer
                                    + " lobbyProbe="
                                    + lastProbe
                                    + " (check Core bootstrap, Redis and proxy routing)");
            warnAt = started + TimeUnit.MINUTES.toNanos(1);
        }
        if (batch.isEmpty() || probing) return;
        probing = true;
        CompletableFuture.completedFuture(null)
                .thenCompose(ignored -> lobbyReady.get())
                .orTimeout(1, TimeUnit.SECONDS)
                .thenCompose(
                        ready -> {
                            lastProbe = Boolean.TRUE.equals(ready) ? "ready" : "unavailable";
                            if (!Boolean.TRUE.equals(ready) || closed)
                                return CompletableFuture.completedFuture(null);
                            return scheduler.supplyGlobal(
                                    () -> {
                                        batch.forEach(
                                                (id, request) -> attempt(id, request, started));
                                        return null;
                                    });
                        })
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure != null)
                                lastProbe =
                                        (failure instanceof CompletionException
                                                                && failure.getCause() != null
                                                        ? failure.getCause()
                                                        : failure)
                                                .getClass()
                                                .getSimpleName();
                            probing = false;
                        });
    }

    /** Revoked seats cannot log into Core. Retry on retirement until actual departure. */
    private void disconnect(Player player, UUID id, Request request) {
        scheduler.runEntity(
                player,
                () -> {
                    if (current(id, request)
                            && plugin.getServer().getPlayer(id) == player
                            && player.isOnline()
                            && disconnectOnReturn.test(id)) {
                        player.kick(Component.text("Test session released."));
                    }
                });
    }

    private boolean current(UUID id, Request request) {
        return !closed && pending.get(id) == request && request.current().getAsBoolean();
    }

    private boolean canRoute(UUID id, Request request, long started) {
        return current(id, request)
                && System.nanoTime() - started < TimeUnit.SECONDS.toNanos(1)
                && !disconnectOnReturn.test(id);
    }

    private void attempt(UUID id, Request request, long started) {
        if (!canRoute(id, request, started)) return;
        var player = plugin.getServer().getPlayer(id);
        if (player == null || !player.isOnline()) return;
        router.route(player, returnServer, () -> canRoute(id, request, started));
    }

    @Override
    public void close() {
        synchronized (this) {
            closed = true;
        }
        retryTask.cancel();
        var failure = new IllegalStateException("Worker return router closed");
        pending.values().forEach(request -> request.retired().completeExceptionally(failure));
        pending.clear();
        departures.values().forEach(future -> future.completeExceptionally(failure));
        departures.clear();
    }
}
