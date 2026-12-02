package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/**
 * Worker-only return queue. A successful plugin-message write is not a proxy transfer
 * acknowledgement, so requests stay queued until the player actually leaves this backend.
 */
final class WorkerReturnRouter implements AutoCloseable {
    private static final long RETRY_PERIOD_TICKS = 40L;

    private final Plugin plugin;
    private final PluginMessagePlayerRouter router;
    private final String returnServer;
    private final Map<UUID, BooleanSupplier> pending = new ConcurrentHashMap<>();
    private final java.util.Map<UUID, java.util.concurrent.CompletableFuture<Void>> departures =
            new ConcurrentHashMap<>();
    private final ScheduledTask retryTask;

    WorkerReturnRouter(Plugin plugin, PluginMessagePlayerRouter router, String returnServer) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.router = Objects.requireNonNull(router, "router");
        this.returnServer = requireServer(returnServer);
        this.retryTask =
                new PlatformScheduler(plugin)
                        .runGlobalTimer(this::retryPending, RETRY_PERIOD_TICKS, RETRY_PERIOD_TICKS);
    }

    void request(Player player) {
        Objects.requireNonNull(player, "player");
        request(player.getUniqueId());
    }

    void request(UUID playerId) {
        request(playerId, () -> true);
    }

    void request(UUID playerId, BooleanSupplier current) {
        Objects.requireNonNull(playerId, "playerId");
        if (!current.getAsBoolean()) return;
        pending.put(playerId, current);
        attempt(playerId);
    }

    void cancel(UUID playerId) {
        pending.remove(playerId);
    }

    java.util.concurrent.CompletionStage<Void> requestAndAwaitDeparture(UUID playerId) {
        var future =
                departures.computeIfAbsent(
                        playerId, ignored -> new java.util.concurrent.CompletableFuture<>());
        request(playerId);
        return future;
    }

    private void retryPending() {
        for (UUID playerId : Set.copyOf(pending.keySet())) attempt(playerId);
        for (UUID playerId : Set.copyOf(departures.keySet())) {
            if (plugin.getServer().getPlayer(playerId) == null) {
                var complete = departures.remove(playerId);
                if (complete != null) complete.complete(null);
            }
        }
    }

    private void attempt(UUID playerId) {
        BooleanSupplier current = pending.get(playerId);
        if (current == null) return;
        Player player = plugin.getServer().getPlayer(playerId);
        if (player == null || !player.isOnline() || !current.getAsBoolean()) {
            pending.remove(playerId, current);
            return;
        }
        router.route(
                        player,
                        returnServer,
                        () -> pending.get(playerId) == current && current.getAsBoolean())
                .exceptionally(failure -> null);
    }

    @Override
    public void close() {
        retryTask.cancel();
        pending.clear();
        departures
                .values()
                .forEach(
                        f ->
                                f.completeExceptionally(
                                        new IllegalStateException("Worker return router closed")));
        departures.clear();
    }

    private static String requireServer(String server) {
        String value = Objects.requireNonNull(server, "returnServer").trim();
        if (value.isEmpty()) throw new IllegalArgumentException("returnServer must not be blank");
        return value;
    }
}
