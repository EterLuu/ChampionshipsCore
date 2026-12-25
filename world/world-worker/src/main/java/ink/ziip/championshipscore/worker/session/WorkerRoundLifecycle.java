package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.protocol.*;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.worker.runtime.WorkerGameRuntime.Settlement;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

public final class WorkerRoundLifecycle {
    private final WorkerMatchSession host;

    WorkerRoundLifecycle(WorkerMatchSession host) {
        this.host = host;
    }

    CompletionStage<Boolean> prepare() {
        synchronized (host) {
            if (host.state() == MatchState.READY || host.state() == MatchState.ROUTING) {
                return CompletableFuture.completedFuture(true);
            }
            if (host.state() != MatchState.CREATED) return CompletableFuture.completedFuture(true);
            host.transitionTo(MatchState.PREPARING);
        }
        if (!host.runtime().prepare(host)) return failPreparation("manifest-config-hash-mismatch");
        var world = host.worlds().prepare(host.manifest());
        if (world == null) return failPreparation("required-world-not-loaded");

        var retained = host.arrivals().retainOnlinePlayers();
        CompletionStage<MatchEvent> published;
        synchronized (host) {
            if (host.released() || host.state() != MatchState.PREPARING) {

                return CompletableFuture.completedFuture(false);
            }
            host.transitionTo(MatchState.READY);
            published =
                    host.events()
                            .emit(
                                    MatchEventType.READY,
                                    Map.of(
                                            "workerId",
                                            host.config.workerId(),
                                            "configHash",
                                            host.manifest().configHash(),
                                            "retainedPlayers",
                                            retained));
        }
        host.audience().updateSidebar();
        return published.thenCompose(
                ignored ->
                        host.scheduler.supplyGlobal(
                                () -> {
                                    if (host.released() || host.state().terminal()) return true;
                                    host.arrivals().admitRetained(host.returnRouter);
                                    return true;
                                }));
    }

    public CompletionStage<Boolean> startCommit() {
        synchronized (host) {
            if (host.state() == MatchState.COUNTDOWN || host.state() == MatchState.RUNNING) {
                return CompletableFuture.completedFuture(true);
            }
            if ((host.state() != MatchState.READY && host.state() != MatchState.ROUTING)
                    || !host.arrivals().ready()) {
                return CompletableFuture.completedFuture(false);
            }
            // Formal and manual matches may have no players connected when Core commits.
            if (host.state() == MatchState.READY) host.transitionTo(MatchState.ROUTING);
            host.transitionTo(MatchState.COUNTDOWN);
        }
        host.clock().countdown();
        host.runtime().start(host);
        return CompletableFuture.completedFuture(true);
    }

    public void beginRunning() {
        synchronized (host) {
            if (host.state() != MatchState.COUNTDOWN) return;
        }
        if (!host.worlds().startMatch(host.manifest(), host::portalDeparture)) {
            abort("worlds-unavailable-before-start");
            return;
        }

        boolean transitioned;
        synchronized (host) {
            transitioned = host.state() == MatchState.COUNTDOWN;
            if (transitioned) {
                host.clock().markStarted();
                host.transitionTo(MatchState.RUNNING);
                host.events().emit(MatchEventType.STARTED, Map.of());
            }
        }
        if (!transitioned) {
            host.worlds().endMatch();
            return;
        }
        host.audience().updateSidebar();
        host.runtime().running(host);
        host.clock().start();
    }

    public CompletionStage<Boolean> finish(String reason) {
        return settle(() -> host.runtime().decide(reason), reason);
    }

    public CompletionStage<Boolean> settle(Settlement result) {
        return settle(() -> result, "game-over");
    }

    private CompletionStage<Boolean> settle(
            java.util.function.Supplier<Settlement> decide, String reason) {
        Settlement outcome;
        synchronized (host) {
            if (host.state().terminal() || host.state() == MatchState.SETTLING)
                return CompletableFuture.completedFuture(true);
            if (host.released() || host.state() != MatchState.RUNNING)
                return CompletableFuture.completedFuture(false);
            outcome = decide.get();
            if (outcome != null) host.transitionTo(MatchState.SETTLING);
        }
        if (outcome == null) return abort(reason);
        stopRound();
        CompletionStage<MatchEvent> published;
        synchronized (host) {
            if (host.released() || host.state() != MatchState.SETTLING)
                return CompletableFuture.completedFuture(false);
            host.transitionTo(MatchState.FINISHED);
            published = host.events().emit(MatchEventType.FINISHED, outcome.attributes());
        }
        try {
            outcome.display().run();
            if (!host.coreSettlement())
                host.scheduler.runGlobalLater(host.departure()::release, 200L);
        } catch (RuntimeException failure) {
            host.plugin().getLogger().log(Level.WARNING, "Unable to show match results", failure);
            if (!host.coreSettlement()) host.departure().release();
        }
        return published.thenApply(ignored -> true);
    }

    public CompletionStage<Boolean> abort(String reason) {
        return abort(reason, Set.of());
    }

    public CompletionStage<Boolean> abort(String reason, Set<UUID> disconnectPlayers) {
        boolean terminal;
        synchronized (host) {
            if (!disconnectPlayers.isEmpty()
                    && (!host.testRun() || !host.participants().revoke(disconnectPlayers)))
                return CompletableFuture.failedFuture(
                        new IllegalArgumentException("invalid test disconnect roster"));
            if (!disconnectPlayers.isEmpty()) host.rememberRevocations(disconnectPlayers);
            terminal = host.state().terminal();
            if (!terminal) host.transitionTo(MatchState.ABORTED);
        }
        if (terminal) {
            host.departure().release();
            return CompletableFuture.completedFuture(true);
        }
        stopRound();

        CompletionStage<MatchEvent> published =
                host.events().emit(MatchEventType.ABORTED, Map.of("reason", reason));
        host.departure().release();
        return published.thenApply(ignored -> true);
    }

    private CompletionStage<Boolean> failPreparation(String reason) {
        synchronized (host) {
            if (host.released() || host.state() != MatchState.PREPARING)
                return CompletableFuture.completedFuture(false);
            host.transitionTo(MatchState.ABORTED);
        }
        stopRound();
        CompletionStage<MatchEvent> published =
                host.events().emit(MatchEventType.PREPARE_FAILED, Map.of("reason", reason));
        host.departure().release();
        return published.thenApply(ignored -> true);
    }

    private void stopRound() {
        host.cleanup(
                host.runtime()::close,
                host.recovery()::close,
                host.travel()::clear,
                host.scatter::cancelPending,
                host.clock()::close,
                host.worlds()::endMatch);
    }

    boolean canContinueEvent(MatchManifest next, MatchCommand command) {
        synchronized (host) {
            return host.awaitingEventSettlement()
                    && host.runtime().supportsHandoff()
                    && host.manifest().gameType() == next.gameType()
                    && next.runMode().formalEvent()
                    && host.matchId().toString().equals(command.attributes().get("previousMatchId"))
                    && Long.toString(host.epoch()).equals(command.attributes().get("previousEpoch"))
                    && "true".equals(command.attributes().get("coreSettlement"))
                    && host.manifest().participants().stream()
                            .filter(p -> p.role() == ParticipantRole.PLAYER)
                            .map(p -> Map.entry(p.uuid(), p.teamId()))
                            .collect(java.util.stream.Collectors.toSet())
                            .equals(
                                    next.participants().stream()
                                            .filter(p -> p.role() == ParticipantRole.PLAYER)
                                            .map(p -> Map.entry(p.uuid(), p.teamId()))
                                            .collect(java.util.stream.Collectors.toSet()));
        }
    }
}
