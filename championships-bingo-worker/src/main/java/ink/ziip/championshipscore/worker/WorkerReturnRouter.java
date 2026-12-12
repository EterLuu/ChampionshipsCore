package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** A proxy write is a request. Only absence from the backend confirms terminal departure. */
final class WorkerReturnRouter implements AutoCloseable {
    private record Request(BooleanSupplier current, CompletableFuture<Void> retired) {}

    private static final long RETRY_PERIOD_TICKS = 20L;
    private final Plugin plugin;
    private final PlatformScheduler scheduler;
    private final PluginMessagePlayerRouter router;
    private final String returnServer;
    private final Supplier<CompletionStage<Boolean>> lobbyReady;
    private final Map<UUID, Request> pending = new ConcurrentHashMap<>();
    private final Map<UUID, CompletableFuture<Void>> departures = new ConcurrentHashMap<>();
    private final ScheduledTask retryTask;
    private volatile boolean closed;
    private volatile boolean probing;
    private volatile String lastProbe = "pending";
    private long warnAt;

    WorkerReturnRouter(
            Plugin plugin,
            PluginMessagePlayerRouter router,
            String returnServer,
            Supplier<CompletionStage<Boolean>> lobbyReady) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.router = Objects.requireNonNull(router, "router");
        this.returnServer = Objects.requireNonNull(returnServer).trim();
        if (this.returnServer.isEmpty()) throw new IllegalArgumentException("Empty return server");
        this.lobbyReady = Objects.requireNonNull(lobbyReady);
        this.scheduler = new PlatformScheduler(plugin);
        this.retryTask =
                scheduler.runGlobalTimer(
                        this::retryPending, RETRY_PERIOD_TICKS, RETRY_PERIOD_TICKS);
    }

    /** The request retires on disconnect or replacement, including a newer admission. */
    CompletionStage<Void> request(UUID id, BooleanSupplier current) {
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

    void cancel(UUID id) {
        var previous = pending.remove(id);
        if (previous != null) previous.retired().complete(null);
    }

    synchronized CompletionStage<Void> requestAndAwaitDeparture(UUID id) {
        if (closed)
            return CompletableFuture.failedFuture(new IllegalStateException("Router closed"));
        var future = departures.computeIfAbsent(id, ignored -> new CompletableFuture<>());
        request(id, () -> true);
        return future.minimalCompletionStage();
    }

    /** One read per batch. Resolve disconnects even while the lobby or Redis is offline. */
    void retryPending() {
        if (closed) return;
        departures.forEach(
                (id, future) -> {
                    if (plugin.getServer().getPlayer(id) == null && departures.remove(id, future))
                        future.complete(null);
                });
        pending.forEach(
                (id, request) -> {
                    var player = plugin.getServer().getPlayer(id);
                    if ((player == null || !player.isOnline() || !request.current().getAsBoolean())
                            && pending.remove(id, request)) request.retired().complete(null);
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
        if (probing) return;
        var batch = Map.copyOf(pending);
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

    private boolean current(UUID id, Request request, long started) {
        return !closed
                && pending.get(id) == request
                && System.nanoTime() - started < TimeUnit.SECONDS.toNanos(1)
                && request.current().getAsBoolean();
    }

    private void attempt(UUID id, Request request, long started) {
        if (!current(id, request, started)) return;
        var player = plugin.getServer().getPlayer(id);
        if (player == null || !player.isOnline()) return;
        router.route(player, returnServer, () -> current(id, request, started));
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
