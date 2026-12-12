package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;

/** Owns the exit barrier between one match and the next. */
final class WorkerDeparture implements WorkerTestRelease.Effects, AutoCloseable {
    private final WorkerMatchSession session;
    private final Plugin plugin;
    private final PlatformScheduler scheduler;
    private final WorkerReturnRouter returnRouter;
    private final DurableEventOutbox events;
    private final WorkerConfig config;
    private final Runnable worldReset;
    private final WorkerTestReleaseJournal testReleaseJournal;
    private final Supplier<WorkerMatchSession> active;
    private final WorkerTestRelease test;
    private volatile CompletableFuture<Void> returning;
    private final Set<CompletableFuture<Void>> retiring = ConcurrentHashMap.newKeySet();

    WorkerDeparture(
            WorkerMatchSession session,
            Plugin plugin,
            WorkerConfig config,
            WorkerReturnRouter router,
            DurableEventOutbox events,
            Runnable reset,
            WorkerTestReleaseJournal journal,
            Supplier<WorkerMatchSession> active) {
        this.session = session;
        this.plugin = plugin;
        this.scheduler = new PlatformScheduler(plugin);
        this.returnRouter = router;
        this.events = events;
        this.config = config;
        this.worldReset = reset;
        this.testReleaseJournal = journal;
        this.active = active;
        test =
                session.testRun()
                        ? new WorkerTestRelease(this, config.allowWorldReuseWithoutReset())
                        : null;
    }

    boolean complete() {
        if (test != null) return test.released();
        var result = returning;
        return result != null && result.isDone() && !result.isCompletedExceptionally();
    }

    /**
     * Ordinary matches wait for entity cleanup and return dispatch. TEST additionally waits for
     * departure and durable publication (or recovery after the world reset).
     */
    synchronized CompletionStage<Void> release() {
        if (test != null) return test.release();
        if (returning != null && !returning.isCompletedExceptionally()) return returning;
        if (!terminal()) throw new IllegalStateException("Cannot release a live match");
        var result = new CompletableFuture<Void>();
        returning = result;
        try {
            List<UUID> ids = participants();
            session.detachRoster();
            var cleanup = new ArrayList<>(retiring);
            for (var id : ids) cleanup.add(returnPlayer(session.participant(id)));
            CompletableFuture.allOf(cleanup.toArray(CompletableFuture[]::new))
                    .thenCompose(
                            ignored ->
                                    scheduler.supplyGlobal(
                                            () -> {
                                                if (active.get() == session) worldReset.run();
                                                return true;
                                            }))
                    .whenComplete(
                            (ignored, failure) -> {
                                if (failure == null) result.complete(null);
                                else {
                                    result.completeExceptionally(failure);
                                    plugin.getLogger()
                                            .log(
                                                    Level.SEVERE,
                                                    "Bingo return dispatch failed",
                                                    failure);
                                }
                            });
        } catch (RuntimeException failure) {
            result.completeExceptionally(failure);
            throw failure;
        }
        return result;
    }

    /** A continuing round retains players, but spectators absent from its manifest must leave. */
    CompletionStage<Void> handoff(MatchManifest next) {
        var retained =
                next.participants().stream()
                        .map(PlayerSnapshot::uuid)
                        .collect(java.util.stream.Collectors.toSet());
        session.detachRoster();
        var cleanup = new ArrayList<>(retiring);
        for (UUID id : participants()) {
            if (!retained.contains(id)) cleanup.add(returnPlayer(session.participant(id)));
            else cleanup.add(clearPlayer(id, true, this::checkCurrent));
        }
        return CompletableFuture.allOf(cleanup.toArray(CompletableFuture[]::new));
    }

    private void checkCurrent() {
        if (active.get() != session) throw new IllegalStateException("Bingo session was replaced");
    }

    void removed(PlayerSnapshot role) {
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
                            && (owner == null || !owner.owns(id));
                };
        return scheduler
                .runEntityFuture(
                        player,
                        () -> {
                            var current = session.participant(id);
                            if (active.get() == session
                                    && connected.getAsBoolean()
                                    && (current == null || current == role))
                                session.clearPlayer(player, role, false);
                        })
                .handle(
                        (ignored, failure) -> {
                            if (failure != null)
                                plugin.getLogger()
                                        .log(
                                                Level.WARNING,
                                                "Unable to clear Bingo player before return " + id,
                                                failure);
                            if (connected.getAsBoolean()) returnRouter.request(id, connected);
                            return null;
                        });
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
                            session.clearPlayer(player, role, retained);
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
    public void close() {
        if (test != null) test.close();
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
                        .map(id -> returnRouter.requestAndAwaitDeparture(id).toCompletableFuture())
                        .toList();
        return CompletableFuture.allOf(departures.toArray(CompletableFuture[]::new));
    }

    public CompletionStage<MatchEvent> reserveEvent(boolean reuse) {
        return session.events().reserveRelease(reuse);
    }

    public Map<String, UUID> worldIds() {
        var ids = new LinkedHashMap<String, UUID>();
        for (String name : List.of(config.overworld(), config.nether(), config.end())) {
            var world = plugin.getServer().getWorld(name);
            if (world == null)
                throw new IllegalStateException("release world is unavailable: " + name);
            ids.put(name, world.getUID());
        }
        return ids;
    }

    public void stage(WorkerTestReleaseJournal.Pending pending) {
        if (testReleaseJournal == null)
            throw new IllegalStateException("test release journal is unavailable");
        try {
            testReleaseJournal.stage(pending);
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    public void resetWorlds() {
        worldReset.run();
    }

    public CompletionStage<Void> publish(MatchEvent event) {
        return events.publishEvent(event).thenApply(ignored -> null);
    }

    public void failed(Throwable failure) {
        plugin.getLogger().log(Level.WARNING, "Test Bingo resources remain owned", failure);
    }
}
