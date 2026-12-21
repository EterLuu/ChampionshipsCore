package ink.ziip.championshipscore.worker.routing;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.session.WorkerRelease;
import ink.ziip.championshipscore.worker.storage.DurableEventOutbox;
import ink.ziip.championshipscore.worker.storage.WorkerMatchJournal;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;

/** Owns the exit barrier between one match and the next. */
public final class WorkerDeparture implements WorkerRelease.Effects, AutoCloseable {
    public static final long CLEANUP_SECONDS = 60;
    private final WorkerMatchSession session;
    private final Plugin plugin;
    private final PlatformScheduler scheduler;
    private final WorkerReturnRouter returnRouter;
    private final DurableEventOutbox events;

    private final Supplier<CompletionStage<Void>> worldReset;
    private final WorkerMatchJournal journal;
    private final Supplier<WorkerMatchSession> active;
    private final WorkerRelease release;
    private io.papermc.paper.threadedregions.scheduler.ScheduledTask retry;
    private boolean closed;

    private final Set<CompletableFuture<Void>> retiring = ConcurrentHashMap.newKeySet();

    public WorkerDeparture(
            WorkerMatchSession session,
            Plugin plugin,
            WorkerConfig config,
            WorkerReturnRouter router,
            DurableEventOutbox events,
            Supplier<CompletionStage<Void>> reset,
            WorkerMatchJournal journal,
            Supplier<WorkerMatchSession> active) {
        this.session = session;
        this.plugin = plugin;
        this.scheduler = new PlatformScheduler(plugin);
        this.returnRouter = router;
        this.events = events;

        this.worldReset = reset;
        this.journal = journal;
        this.active = active;
        release = new WorkerRelease(this, false);
    }

    public boolean complete() {
        return release.released();
    }

    public CompletionStage<Void> release() {
        return release.release();
    }

    /** A continuing round retains players, but spectators absent from its manifest must leave. */
    public CompletionStage<Void> handoff(MatchManifest next, Runnable checkHandoff) {
        checkHandoff.run();
        var retained =
                next.participants().stream()
                        .map(PlayerSnapshot::uuid)
                        .collect(java.util.stream.Collectors.toSet());
        session.detachRoster();
        var cleanup = new ArrayList<>(retiring);
        for (UUID id : participants()) {
            if (!retained.contains(id)) cleanup.add(returnPlayer(session.participant(id)));
            else
                cleanup.add(
                        clearPlayer(
                                id,
                                true,
                                () -> {
                                    checkHandoff.run();
                                    checkCurrent();
                                }));
        }
        return CompletableFuture.allOf(cleanup.toArray(CompletableFuture[]::new));
    }

    private void checkCurrent() {
        if (active.get() != session) throw new IllegalStateException("Bingo session was replaced");
    }

    public void removed(PlayerSnapshot role) {
        // A round cannot hand off the world while a removed seat is still clearing its entity.
        var pending = returnPlayer(role);
        retiring.add(pending);
        pending.whenComplete((ignored, failure) -> retiring.remove(pending));
    }

    private CompletableFuture<Void> returnPlayer(PlayerSnapshot role) {
        if (role == null) return CompletableFuture.completedFuture(null);
        UUID id = role.uuid();
        Player player = plugin.getServer().getPlayer(id);
        if (player == null) return CompletableFuture.completedFuture(null);
        BooleanSupplier connected =
                () -> {
                    var owner = active.get();
                    return plugin.getServer().getPlayer(id) == player
                            && owner == session
                            && !owner.owns(id)
                            && session.mayReturn(id);
                };
        return scheduler
                .runEntityFuture(
                        player,
                        () -> {
                            var current = session.participant(id);
                            if (active.get() == session
                                    && connected.getAsBoolean()
                                    && (current == null || current == role))
                                session.seats().clearPlayer(player, role, false);
                        })
                .handle(
                        (ignored, failure) -> {
                            if (failure != null)
                                plugin.getLogger()
                                        .log(
                                                Level.WARNING,
                                                "Unable to clear Bingo player before return " + id,
                                                failure);
                            return connected.getAsBoolean()
                                    ? returnRouter.request(id, connected)
                                    : CompletableFuture.<Void>completedFuture(null);
                        })
                .thenCompose(stage -> stage);
    }

    private CompletableFuture<Void> clearPlayer(UUID id, boolean retained, Runnable checkActive) {
        var role = session.participant(id);
        if (role == null) return CompletableFuture.completedFuture(null);
        Player player = plugin.getServer().getPlayer(id);
        if (player == null) return CompletableFuture.completedFuture(null);
        return scheduler
                .supplyEntity(
                        player,
                        () -> {
                            checkActive.run();
                            if (plugin.getServer().getPlayer(id) != player
                                    || active.get() != session
                                    || session.participant(id) != role) return false;
                            session.seats().clearPlayer(player, role, retained);
                            return true;
                        })
                .thenCompose(
                        executed ->
                                scheduler.supplyGlobal(
                                        () -> {
                                            checkActive.run();
                                            var online = plugin.getServer().getPlayer(id);
                                            if (!Boolean.TRUE.equals(executed)
                                                    && online != null
                                                    && (!retained || online == player))
                                                throw new IllegalStateException(
                                                        "Bingo entity cleanup retired while"
                                                                + " connection remains");
                                            return (Void) null;
                                        }));
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (retry != null) retry.cancel();
        release.close();
    }

    @Override
    public boolean terminal() {
        return session.state().terminal();
    }

    @Override
    public List<UUID> participants() {
        return session.roster().stream().map(PlayerSnapshot::uuid).toList();
    }

    @Override
    public CompletionStage<Void> global(Supplier<CompletionStage<Void>> action) {
        return scheduler.supplyGlobal(action::get).thenCompose(stage -> stage);
    }

    @Override
    public CompletionStage<Void> clear(List<UUID> ids, Runnable checkActive) {
        checkActive.run();
        session.detachRoster();
        var cleanup = new ArrayList<>(retiring);
        for (var id : ids) cleanup.add(clearPlayer(id, false, checkActive));
        return CompletableFuture.allOf(cleanup.toArray(CompletableFuture[]::new));
    }

    public CompletionStage<Void> depart(List<UUID> ids) {
        // Batch all proxy requests in one global task, including on 64-player releases.
        var departures =
                ids.stream()
                        .map(
                                id -> {
                                    var connection = plugin.getServer().getPlayer(id);
                                    if (connection == null)
                                        return CompletableFuture.<Void>completedFuture(null);
                                    return returnRouter
                                            .requestAndAwaitDeparture(
                                                    id,
                                                    () ->
                                                            active.get() == session
                                                                    && session.mayReturn(id)
                                                                    && plugin.getServer()
                                                                                    .getPlayer(id)
                                                                            == connection)
                                            .toCompletableFuture();
                                })
                        .toList();
        return CompletableFuture.allOf(departures.toArray(CompletableFuture[]::new));
    }

    public CompletionStage<MatchEvent> reserveEvent(boolean reuse) {
        return session.events().reserveRelease(reuse);
    }

    public CompletionStage<Void> stage(MatchEvent event) {
        return CompletableFuture.runAsync(
                () -> {
                    try {
                        journal.reserve(event);
                    } catch (java.io.IOException failure) {
                        throw new java.io.UncheckedIOException(failure);
                    }
                });
    }

    public CompletionStage<Void> resetWorlds() {
        checkCurrent();
        return worldReset.get();
    }

    public CompletionStage<Void> publish(MatchEvent event) {
        return events.publishEvent(event).thenAccept(ignored -> session.releaseIndex());
    }

    public synchronized void failed(Throwable failure) {
        if (closed || retry != null || !plugin.isEnabled()) return;
        plugin.getLogger()
                .log(Level.WARNING, "Bingo resources still owned, retrying cleanup", failure);
        retry =
                scheduler.runGlobalLater(
                        () -> {
                            synchronized (this) {
                                retry = null;
                                if (closed || active.get() != session) return;
                            }
                            release();
                        },
                        100L);
    }
}
