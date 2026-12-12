package ink.ziip.championshipscore.api.game.bingo.execution;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.redis.RedisMatchTransport;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/** Players still need to return after Bingo admission has been disabled. */
final class RemoteBingoLobby implements AutoCloseable {
    private final ChampionshipsCore plugin;
    private final RemoteBingoRecovery recovery;
    private final String workerId;
    private final Map<String, RedisMatchTransport> targets = new HashMap<>();
    private final ScheduledTask renewal;
    private boolean pending;
    private boolean failed;
    private boolean closed;

    RemoteBingoLobby(
            ChampionshipsCore plugin, RemoteBingoRecovery recovery, @Nullable String workerId) {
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
            plugin.getLogger().log(Level.WARNING, "Cannot signal Bingo lobby readiness", failure);
        if (failure == null && failed) plugin.getLogger().info("Bingo lobby readiness restored");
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
                                                "Bingo lobby readiness will expire",
                                                failure);
                                return null;
                            });
        }
        targets.clear();
    }
}
