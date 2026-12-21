package ink.ziip.championshipscore.games.world.execution.control;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldMatch;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.redis.RedisMatchTransport;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;
import java.util.logging.Level;

public final class WorldStopService {
    private final RuntimePlugin plugin;
    private final Map<UUID, RemoteWorldMatch> matches;
    private final Supplier<RedisMatchTransport> transport;
    private final WorldRecoveryActions actions;

    public WorldStopService(
            RuntimePlugin plugin,
            Map<UUID, RemoteWorldMatch> matches,
            Supplier<RedisMatchTransport> transport,
            WorldRecoveryActions actions) {
        this.plugin = plugin;
        this.matches = matches;
        this.transport = transport;
        this.actions = actions;
    }

    /**
     * Stops one UUID-selected match only. Running matches ask the worker to finish and publish its
     * authoritative result; pre-start reservations are aborted because no valid score exists yet.
     */
    public CompletionStage<Boolean> stopMatch(
            UUID matchId, String reason, boolean normalSettlement) {
        RemoteWorldMatch match = matches.get(matchId);
        if (match != null && match.manifest().runMode().test() && !normalSettlement) {
            actions.failMatch(match, reason, null);
            return awaitTestRelease(match)
                    .thenApply(ignored -> true)
                    .exceptionally(failure -> false);
        }
        if (match == null || match.state().terminal())
            return CompletableFuture.completedFuture(false);
        if (normalSettlement) {
            if (match.state() != MatchState.RUNNING)
                return CompletableFuture.completedFuture(false);
            return requestNormalStop(match, reason);
        }

        actions.failMatch(match, reason, null);
        return match.terminalFuture()
                .orTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                .thenApply(ignored -> true)
                .exceptionally(failure -> false);
    }

    private CompletionStage<Void> awaitTestRelease(RemoteWorldMatch match) {
        return match.resourcesReleasedFuture()
                .orTimeout(
                        Math.max(
                                120L,
                                (long) CCConfig.WORLD_READY_TIMEOUT_SECONDS
                                        + CCConfig.WORLD_ARRIVAL_TIMEOUT_SECONDS),
                        java.util.concurrent.TimeUnit.SECONDS);
    }

    /** Natural test rounds wait for backend release before starting the next round. */
    public CompletionStage<Void> awaitTestResources() {
        return CompletableFuture.allOf(
                matches.values().stream()
                        .filter(match -> match.manifest().runMode().test())
                        .map(match -> awaitTestRelease(match).toCompletableFuture())
                        .toArray(CompletableFuture[]::new));
    }

    /** Retain every round's ownership until all Worker release acknowledgements arrive. */
    public CompletionStage<Boolean> stopTestMatches() {
        var owned = matches.values().stream().filter(m -> m.manifest().runMode().test()).toList();
        owned.stream()
                .filter(match -> !match.resourcesReleased())
                .forEach(match -> actions.failMatch(match, "test-session-stop", null));
        return CompletableFuture.allOf(
                        owned.stream()
                                .map(m -> awaitTestRelease(m).toCompletableFuture())
                                .toArray(CompletableFuture[]::new))
                .thenApply(
                        ignored -> {
                            for (var match : owned) {
                                matches.remove(match.manifest().matchId(), match);
                            }
                            return true;
                        });
    }

    private CompletionStage<Boolean> requestNormalStop(RemoteWorldMatch match, String reason) {
        var current = transport.get();
        if (current == null) {
            actions.failMatch(match, reason + "-normal-stop-transport-unavailable", null);
            return match.terminalFuture().handle((ignored, failure) -> false);
        }
        if (!match.markNormalStopRequested()) {
            return match.terminalFuture()
                    .handle(
                            (ignored, failure) ->
                                    failure == null && match.state() == MatchState.FINISHED);
        }
        return current.publishCommand(match.forceEndCommand(reason))
                .handle(
                        (ignored, publishFailure) -> {
                            if (publishFailure != null)
                                actions.failMatch(
                                        match,
                                        reason + "-normal-stop-publish-failed",
                                        publishFailure);
                            return publishFailure == null;
                        })
                .thenCompose(
                        accepted -> {
                            if (!accepted) return CompletableFuture.completedFuture(false);
                            if (match.manifest().runMode().test()) {
                                // TEST/TEST_EVENT ownership ends only after the Worker has
                                // cleaned entities, reset/reused its worlds and published
                                // RELEASED. A terminal FINISHED/ABORTED event alone is not
                                // sufficient, and a short terminal timeout must not abort
                                // the Core session while that release is still in flight.
                                return match.resourcesReleasedFuture()
                                        .orTimeout(
                                                Math.max(
                                                        120L,
                                                        (long) CCConfig.WORLD_READY_TIMEOUT_SECONDS
                                                                + CCConfig
                                                                        .WORLD_ARRIVAL_TIMEOUT_SECONDS),
                                                java.util.concurrent.TimeUnit.SECONDS)
                                        .handle(
                                                (ignored, releaseFailure) -> {
                                                    if (releaseFailure != null)
                                                        plugin.getLogger()
                                                                .log(
                                                                        Level.WARNING,
                                                                        "Remote world test stop is"
                                                                            + " waiting for Worker"
                                                                            + " RELEASED match="
                                                                                + match.manifest()
                                                                                        .matchId(),
                                                                        releaseFailure);
                                                    return releaseFailure == null
                                                            && match.resourcesReleased();
                                                });
                            }
                            return match.terminalFuture()
                                    .orTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                                    .handle(
                                            (ignored, terminalFailure) -> {
                                                if (terminalFailure != null)
                                                    actions.failMatch(
                                                            match,
                                                            reason
                                                                    + "-normal-stop-terminal-timeout",
                                                            terminalFailure);
                                                return terminalFailure == null
                                                        && match.state() == MatchState.FINISHED;
                                            });
                        });
    }
}
