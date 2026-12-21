package ink.ziip.championshipscore.games.world.execution.control;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.database.world.RemoteWorldStore;
import ink.ziip.championshipscore.games.world.bingo.RemoteBingoRounds;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldMatch;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.transport.DeliveryDisposition;
import ink.ziip.championshipscore.protocol.transport.MatchInboundMessage;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;

public final class WorldRecoveryActions {
    private final RuntimePlugin plugin;
    private final Map<UUID, RemoteWorldMatch> matches;
    private final RemoteBingoRounds rounds;
    private final PlatformScheduler scheduler;
    private final RemoteWorldStore store;
    private final BooleanSupplier shutdown;

    public WorldRecoveryActions(
            RuntimePlugin plugin,
            Map<UUID, RemoteWorldMatch> matches,
            RemoteBingoRounds rounds,
            PlatformScheduler scheduler,
            RemoteWorldStore store,
            BooleanSupplier shutdown) {
        this.plugin = plugin;
        this.matches = matches;
        this.rounds = rounds;
        this.scheduler = scheduler;
        this.store = store;
        this.shutdown = shutdown;
    }

    public CompletionStage<Void> persistAppliedEvent(MatchEvent event, RemoteWorldMatch match) {
        return plugin.getDatabaseManager()
                .submit(
                        () -> {
                            store.recordProcessed(event, match.state());
                            return true;
                        })
                .thenAccept(
                        ignored -> {
                            if (matches.get(event.matchId()) != match) return;
                            if (event.type() == MatchEventType.RELEASED) {
                                match.confirmResourcesReleased();
                                rounds.released(match);
                                return;
                            }
                            if (shutdown.getAsBoolean() || !plugin.isEnabled()) return;
                            if (match.state() == MatchState.ABORTED
                                    && (event.type() == MatchEventType.PREPARE_FAILED
                                            || event.type() == MatchEventType.FAILED
                                            || event.type() == MatchEventType.ABORTED
                                            || event.type() == MatchEventType.FINISHED)) {
                                scheduler.runGlobal(
                                        () -> {
                                            if (event.type() == MatchEventType.FINISHED)
                                                requestRelease(match, "settlement-rejected");
                                            plugin.getGameManager()
                                                    .remoteWorlds()
                                                    .abort(match.instance());
                                        });
                            }
                        });
    }

    public void failMatch(RemoteWorldMatch match, String reason, Throwable failure) {
        if (org.bukkit.Bukkit.isPrimaryThread()) {
            failMatchOnGlobal(match, reason, failure);
            return;
        }
        // onDisable drains the registrations directly. A late I/O callback must never
        // take over Bukkit cleanup from the server thread, even if scheduling is rejected.
        if (shutdown.getAsBoolean() || !plugin.isEnabled()) return;
        try {
            scheduler.runGlobal(() -> failMatchOnGlobal(match, reason, failure));
        } catch (RuntimeException schedulingFailure) {
            if (failure != null && failure != schedulingFailure)
                schedulingFailure.addSuppressed(failure);
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            "Cannot schedule world cleanup for " + match.manifest().matchId(),
                            schedulingFailure);
        }
    }

    public void failMatchOnGlobal(RemoteWorldMatch match, String reason, Throwable failure) {
        if (matches.get(match.manifest().matchId()) != match || match.resourcesReleased()) return;
        if (match.state() == MatchState.SETTLING) return;
        if (match.state().terminal()) {
            requestRelease(match, reason);
            return;
        }
        if (match.cancelUnsent(() -> cancelUnsent(match.manifest()))) {
            match.resourcesReleasedFuture().thenRun(() -> rounds.released(match));
            plugin.getGameManager().remoteWorlds().abort(match.instance());
            if (failure != null)
                plugin.getLogger()
                        .log(
                                Level.SEVERE,
                                "Unable to open world reservation " + match.manifest().matchId(),
                                failure);
            return;
        }
        match.abortLocally();
        if (failure != null)
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            "Remote world failed match="
                                    + match.manifest().matchId()
                                    + " reason="
                                    + reason,
                            failure);
        else
            plugin.getLogger()
                    .warning(
                            "Remote world aborted match="
                                    + match.manifest().matchId()
                                    + " reason="
                                    + reason);
        requestRelease(match, reason);
        plugin.getGameManager().remoteWorlds().abort(match.instance());
        CompletionStage<Void> stateUpdate =
                updateStateAsync(
                        match.manifest().matchId(), match.manifest().epoch(), MatchState.ABORTED);
        stateUpdate.exceptionally(
                databaseFailure -> {
                    plugin.getLogger()
                            .log(
                                    Level.SEVERE,
                                    "Unable to persist aborted remote world",
                                    databaseFailure);
                    return null;
                });
    }

    public void updateState(RemoteWorldMatch match) {
        updateStateAsync(match.manifest().matchId(), match.manifest().epoch(), match.state())
                .exceptionally(
                        failure -> {
                            failMatch(match, "state-persistence-failed", failure);
                            return null;
                        });
    }

    private CompletionStage<Void> updateStateAsync(UUID matchId, long epoch, MatchState state) {
        return plugin.getDatabaseManager()
                .submit(
                        () -> {
                            store.updateState(matchId, epoch, state);

                            return null;
                        });
    }

    private CompletionStage<Void> cancelUnsent(MatchManifest manifest) {
        return plugin.getDatabaseManager()
                .submit(
                        () -> {
                            store.cancelUnsent(manifest.matchId(), manifest.epoch());
                            return null;
                        });
    }

    public void requestRelease(RemoteWorldMatch match, String reason) {
        if (!match.markAbortRequested()) return;
        match.publishAbort(reason)
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure != null)
                                plugin.getLogger()
                                        .log(
                                                Level.WARNING,
                                                "Unable to request world release for "
                                                        + match.manifest().matchId(),
                                                failure);
                        });
    }

    public CompletionStage<Boolean> open(
            RemoteWorldMatch match, MatchManifest manifest, BooleanSupplier current) {
        var matchId = manifest.matchId();
        // Register before the first asynchronous write. Withdrawals and shutdown see the
        // very same roster and cancellation barrier as READY and all subsequent events.
        matches.put(matchId, match);

        var saved =
                CompletableFuture.completedFuture(null)
                        .thenCompose(
                                ignored ->
                                        plugin.getDatabaseManager()
                                                .<Void>submit(
                                                        () -> {
                                                            store.create(manifest);

                                                            return null;
                                                        }));
        var opened =
                match.open(
                        saved,
                        () -> {
                            if (!current.getAsBoolean() || matches.get(matchId) != match)
                                throw new java.util.concurrent.CancellationException(
                                        "Remote world admission expired");
                            rounds.bindSuccessor(match);
                        });
        try {
            scheduler.runGlobalLater(
                    () -> {
                        var currentState = match.state();
                        if (currentState == MatchState.CREATED
                                || currentState == MatchState.PREPARING)
                            failMatch(match, "ready-timeout", null);
                    },
                    CCConfig.WORLD_READY_TIMEOUT_SECONDS * 20L);
        } catch (RuntimeException failure) {
            failMatch(match, "ready-timeout-scheduling-failed", failure);
        }
        return opened.handle(
                (accepted, failure) -> {
                    if (failure != null) {
                        failMatch(match, "admission-failed", failure);
                        return false;
                    }
                    if (Boolean.TRUE.equals(accepted) && match.state() == MatchState.PREPARING)
                        updateState(match);
                    return Boolean.TRUE.equals(accepted);
                });
    }

    public CompletionStage<DeliveryDisposition> consume(MatchInboundMessage.Event inbound) {
        MatchEvent event = inbound.event();
        RemoteWorldMatch match = matches.get(event.matchId());
        if (match == null || match.manifest().epoch() != event.epoch()) {
            return CompletableFuture.completedFuture(DeliveryDisposition.ACK);
        }
        if (!match.manifest().workerId().equals(inbound.workerId())
                || !match.manifest().slotId().equals(inbound.slotId()))
            return CompletableFuture.completedFuture(DeliveryDisposition.DEAD_LETTER);
        if (match.failedCommit())
            return CompletableFuture.completedFuture(DeliveryDisposition.DEAD_LETTER);
        return match.apply(event)
                .handle(
                        (success, failure) -> {
                            if (failure == null)
                                return success
                                        ? DeliveryDisposition.ACK
                                        : DeliveryDisposition.RETRY;
                            if (!match.failedCommit() || shutdown.getAsBoolean())
                                throw new java.util.concurrent.CompletionException(failure);
                            failMatch(match, "inbox-commit-rejected", failure);
                            return DeliveryDisposition.DEAD_LETTER;
                        });
    }
}
