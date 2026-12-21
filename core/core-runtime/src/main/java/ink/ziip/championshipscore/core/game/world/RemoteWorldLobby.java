package ink.ziip.championshipscore.core.game.world;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.redis.RedisMatchTransport;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/** Players still need to return after world game admission has been disabled. */
public final class RemoteWorldLobby implements AutoCloseable {
    private final RuntimePlugin plugin;
    private final RemoteWorldRecovery recovery;
    private final String workerId;
    private final Map<String, RedisMatchTransport> targets = new HashMap<>();
    private final ScheduledTask renewal;
    private boolean pending;
    private boolean failed;
    private boolean closed;

    public RemoteWorldLobby(
            RuntimePlugin plugin, RemoteWorldRecovery recovery, @Nullable String workerId) {
        this.plugin = plugin;
        this.recovery = recovery;
        this.workerId = workerId;
        var redis = plugin.getRedisManager();
        if (workerId != null) targets.put(workerId, redis.matchTransport(workerId));
        for (String id : recovery.outstandingWorkers())
            targets.computeIfAbsent(id, redis::matchTransport);
        renewal = new PlatformScheduler(plugin).runGlobalTimer(this::pulse, 1L, 20L);
    }

    private synchronized void pulse() {
        if (closed || pending || !plugin.isBootstrapReady()) return;
        targets.keySet().removeIf(id -> !id.equals(workerId) && recovery.available(id));
        if (targets.isEmpty()) {
            close();
            return;
        }
        pending = true;
        try {
            CompletableFuture.allOf(
                            targets.values().stream()
                                    .map(t -> t.advertiseLobby().toCompletableFuture())
                                    .toArray(CompletableFuture[]::new))
                    .whenComplete((ignored, failure) -> finished(failure));
        } catch (RuntimeException failure) {
            finished(failure);
        }
    }

    private synchronized void finished(Throwable failure) {
        pending = false;
        if (closed) return;
        if (failure != null && !failed)
            plugin.getLogger()
                    .log(Level.WARNING, "Cannot signal world game lobby readiness", failure);
        if (failure == null && failed)
            plugin.getLogger().info("World game lobby readiness restored");
        failed = failure != null;
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        renewal.cancel();
        for (var target : targets.values()) {
            CompletableFuture.completedFuture(null)
                    .thenCompose(ignored -> target.withdrawLobby())
                    .exceptionally(
                            failure -> {
                                plugin.getLogger()
                                        .log(
                                                Level.WARNING,
                                                "World game lobby readiness will expire",
                                                failure);
                                return null;
                            });
        }
        targets.clear();
    }
}
