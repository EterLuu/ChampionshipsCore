package ink.ziip.championshipscore.games.world.execution.control;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.games.bingo.execution.RemoteBingoSlot;
import ink.ziip.championshipscore.games.world.bingo.RemoteBingoScoring;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldMatch;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldSlot;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class WorldSettlement {
    private static final Logger LOGGER = Logger.getLogger(RemoteWorldMatch.class.getName());

    private final RemoteWorldMatch owner;
    private final RuntimePlugin plugin;
    private final MatchManifest manifest;
    private final RemoteWorldSlot<?> instance;
    private final MatchStateMachine lifecycle;
    private final RemoteBingoScoring scoring;
    private final CompletableFuture<Void> terminal;
    private final Runnable closeSpectators;
    private final Supplier<PlatformScheduler> scheduler;
    private CompletionStage<Boolean> settlement;

    public WorldSettlement(
            RemoteWorldMatch owner,
            RuntimePlugin plugin,
            MatchManifest manifest,
            RemoteWorldSlot<?> instance,
            MatchStateMachine lifecycle,
            CompletableFuture<Void> terminal,
            Runnable closeSpectators,
            Supplier<PlatformScheduler> scheduler) {
        this.owner = owner;
        this.plugin = plugin;
        this.manifest = manifest;
        this.instance = instance;
        this.lifecycle = lifecycle;
        this.terminal = terminal;
        this.closeSpectators = closeSpectators;
        this.scheduler = scheduler;
        this.scoring =
                instance instanceof RemoteBingoSlot bingo
                        ? new RemoteBingoScoring(plugin, bingo, manifest)
                        : null;
    }

    public boolean applyCompletion(MatchEvent event) {
        synchronized (owner) {
            if (lifecycle.state() != MatchState.RUNNING) return false;
        }
        if (scoring == null) return false;
        scoring.complete(event);
        return true;
    }

    public CompletionStage<Boolean> finish(MatchEvent event) {
        synchronized (owner) {
            if (owner.state() != MatchState.RUNNING && owner.state() != MatchState.SETTLING)
                return CompletableFuture.completedFuture(false);
            if (settlement == null) {
                lifecycle.transitionTo(MatchState.SETTLING);
                // Freeze and submit once. A failed continuation may be redelivered after WAL
                // success.
                if (instance
                        instanceof
                        ink.ziip.championshipscore.games.minehunt.execution.RemoteMineHuntSlot
                                hunt) {
                    try {
                        hunt.acceptResult(event, manifest);
                        settlement = CompletableFuture.completedFuture(true);
                    } catch (RuntimeException invalid) {
                        settlement = CompletableFuture.failedFuture(invalid);
                    }
                } else
                    settlement =
                            CompletableFuture.completedFuture(null)
                                    .thenCompose(
                                            ignored ->
                                                    plugin.getRankManager()
                                                            .addPlayerPointsBatch(
                                                                    scoring.seal(event),
                                                                    instance
                                                                            .getExecutionContext()));
            }
            return settlement
                    .handle(
                            (accepted, failure) ->
                                    scheduler
                                            .get()
                                            .supplyGlobal(
                                                    () ->
                                                            finishOnGlobal(
                                                                    Boolean.TRUE.equals(accepted),
                                                                    failure)))
                    .thenCompose(stage -> stage);
        }
    }

    private boolean finishOnGlobal(boolean accepted, Throwable failure) {
        try {
            synchronized (owner) {
                if (owner.state() != MatchState.SETTLING) return false;
                lifecycle.transitionTo(accepted ? MatchState.FINISHED : MatchState.ABORTED);
            }
            try {
                closeSpectators.run();
            } catch (RuntimeException ex) {
                LOGGER.log(Level.WARNING, "Spectator cleanup failed for " + manifest.matchId(), ex);
            }
            if (!accepted) {
                LOGGER.log(
                        Level.SEVERE,
                        "World settlement rejected for " + manifest.matchId(),
                        failure);
                return true;
            }
            if (scoring != null) scoring.recordDailyWinner();
            instance.completeFromRemote();
            return true;
        } finally {
            terminal.complete(null);
        }
    }
}
