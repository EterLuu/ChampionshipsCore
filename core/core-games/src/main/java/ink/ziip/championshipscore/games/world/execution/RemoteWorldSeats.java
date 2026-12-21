package ink.ziip.championshipscore.games.world.execution;

import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerRoute;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.stream.Collectors;

/** Live player admissions only. The immutable manifest remains the scoring authority. */
final class RemoteWorldSeats {
    private final MatchManifest manifest;
    private final Map<UUID, Seat> players = new LinkedHashMap<>();
    private final ArrayDeque<MatchCommand> removals = new ArrayDeque<>();

    private static final class Seat {
        final PlayerSnapshot player;
        boolean retained;
        boolean arrived;

        Seat(PlayerSnapshot player) {
            this.player = player;
        }
    }

    private final RemoteWorldMatch owner;
    private CompletableFuture<Boolean> publishing;
    private long routingSince;

    RemoteWorldSeats(RemoteWorldMatch owner) {
        this.owner = owner;
        MatchManifest manifest = owner.manifest();
        this.manifest = manifest;
        for (var player : manifest.participants())
            if (player.role() == ParticipantRole.PLAYER)
                players.put(player.uuid(), new Seat(player));
    }

    synchronized boolean active(UUID id) {
        return players.containsKey(id);
    }

    synchronized boolean withdrawn(UUID id) {
        return !active(id)
                && manifest.participants().stream()
                        .anyMatch(
                                player ->
                                        player.role() == ParticipantRole.PLAYER
                                                && player.uuid().equals(id));
    }

    synchronized void retain(UUID id) {
        var seat = players.get(id);
        if (seat != null) seat.retained = true;
    }

    synchronized boolean route(PlayerSnapshot player) {
        var seat = players.get(player.uuid());
        return player.role() == ParticipantRole.SPECTATOR || seat != null && !seat.retained;
    }

    synchronized void arrive(UUID id) {
        var seat = players.get(id);
        if (seat != null) seat.arrived = true;
    }

    synchronized boolean required(PlayerSnapshot player) {
        var seat = players.get(player.uuid());
        return seat != null && manifest.requiresArrival(seat.player, seat.retained);
    }

    synchronized List<UUID> pending() {
        return players.values().stream()
                .filter(seat -> !seat.arrived && required(seat.player))
                .map(seat -> seat.player.uuid())
                .toList();
    }

    synchronized boolean ready() {
        return !players.isEmpty() && removals.isEmpty() && pending().isEmpty();
    }

    /**
     * Stop new routes immediately. Keep the original command until its ordered publication
     * succeeds.
     */
    synchronized void withdraw(Set<UUID> ids) {
        String joined =
                ids.stream()
                        .filter(players::containsKey)
                        .map(UUID::toString)
                        .sorted()
                        .collect(Collectors.joining(","));
        if (joined.isEmpty()) return;
        var command =
                MatchMessages.command(
                        manifest.matchId(),
                        manifest.epoch(),
                        MatchCommandType.REMOVE_PARTICIPANTS,
                        Map.of("players", joined),
                        Clock.systemUTC());
        players.keySet().removeAll(ids);
        removals.addLast(command);
    }

    synchronized MatchCommand nextRemoval() {
        return removals.peekFirst();
    }

    synchronized void published() {
        removals.removeFirst();
    }

    CompletionStage<Boolean> onReady(MatchEvent event) {
        synchronized (owner) {
            if (owner.state() != MatchState.ROUTING
                    && owner.state() != MatchState.PREPARING
                    && owner.state() != MatchState.READY) {
                return CompletableFuture.completedFuture(false);
            }
            String hash = event.attributes().get("configHash");
            if (!manifest.configHash().equals(hash)) {
                throw new IllegalStateException("Worker prepared a different world config hash");
            }
            if (owner.state() == MatchState.ROUTING) return flushRemovalsAndCommit();
            if (owner.state() == MatchState.PREPARING) {
                routingSince = System.currentTimeMillis();
                owner.markReady();
            }
            String retained = event.attributes().getOrDefault("retainedPlayers", "");
            if (!retained.isBlank())
                for (String id : retained.split(",")) {
                    UUID uuid = UUID.fromString(id);
                    this.retain(uuid);
                }
            owner.markRouting();
        }
        owner.spectators().ready();
        var routes =
                manifest.participants().stream()
                        .filter(this::route)
                        .filter(
                                player ->
                                        player.requiredAtStart()
                                                || owner.plugin()
                                                                .getServer()
                                                                .getPlayer(player.uuid())
                                                        != null)
                        .map(
                                player ->
                                        new PlayerRoute(
                                                player.uuid(),
                                                manifest.matchId(),
                                                manifest.epoch(),
                                                owner.workerServer(),
                                                player.role(),
                                                routingSince + 120_000L))
                        .toList();
        dispatchRoutes(routes, 0);
        // Only PLAYER_ARRIVED satisfies a required seat. A proxy write may fail or never reply.
        return flushRemovalsAndCommit();
    }

    private void dispatchRoutes(List<PlayerRoute> routes, int start) {
        int end = RemoteWorldMatch.windowEnd(start, routes.size(), manifest.runMode().test());
        for (int i = start; i < end; i++) {
            var route = routes.get(i);
            if (owner.state().terminal() || route.expiredAt(System.currentTimeMillis())) return;
            if (!routeCurrent(route)) continue;
            int next = i + 1;
            logTestRoute("dispatch", route, next, routes.size(), "");
            try {
                owner.router()
                        .route(route, () -> routeCurrent(route))
                        .whenComplete(
                                (receipt, error) -> {
                                    if (error != null)
                                        logTestRoute(
                                                "route-failed",
                                                route,
                                                next,
                                                routes.size(),
                                                error.getClass().getSimpleName());
                                    else
                                        logTestRoute(
                                                "route-receipt",
                                                route,
                                                next,
                                                routes.size(),
                                                "accepted="
                                                        + receipt.accepted()
                                                        + " detail="
                                                        + receipt.detail());
                                });
            } catch (RuntimeException failure) {
                logTestRoute(
                        "route-failed",
                        route,
                        next,
                        routes.size(),
                        failure.getClass().getSimpleName());
            }
        }
        if (end < routes.size())
            owner.scheduler()
                    .runGlobalLater(
                            () -> dispatchRoutes(routes, end),
                            RemoteWorldMatch.TEST_ROUTE_BATCH_INTERVAL_TICKS);
    }

    private boolean routeCurrent(PlayerRoute route) {
        synchronized (owner) {
            return !owner.state().terminal()
                    && owner.state() != MatchState.SETTLING
                    && !route.expiredAt(System.currentTimeMillis())
                    && !owner.spectators().dynamic(route.playerId())
                    && owner.roleOf(route.playerId()) == route.role()
                    && admittedForTransfer(route.playerId(), route.role());
        }
    }

    boolean admittedForTransfer(UUID id, ParticipantRole role) {
        if (!manifest.runMode().test() || role != ParticipantRole.PLAYER) return true;
        var tests = owner.plugin().getTestSessionManager();
        return tests != null && tests.canTransferParticipant(id);
    }

    CompletionStage<Boolean> onPlayerArrived(MatchEvent event) {
        UUID playerId;
        try {
            playerId = UUID.fromString(RemoteWorldMatch.required(event, "playerId"));
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid PLAYER_ARRIVED event", invalid);
        }
        if (manifest.runMode().test()) {
            owner.plugin()
                    .getLogger()
                    .info(
                            "TEST_ROUTE match="
                                    + manifest.matchId()
                                    + " epoch="
                                    + manifest.epoch()
                                    + " player="
                                    + playerId
                                    + " role="
                                    + event.attributes().getOrDefault("role", "unknown")
                                    + " stage=worker-arrived-event eventSeq="
                                    + event.seq()
                                    + " atMs="
                                    + System.currentTimeMillis());
        }
        synchronized (owner) {
            var role = owner.roleOf(playerId);
            // Delayed arrivals for retired seats are consumed without reviving the admission.
            String reported = event.attributes().get("role");
            if (role == null || !role.name().equals(reported))
                return CompletableFuture.completedFuture(
                        ParticipantRole.PLAYER.name().equals(reported) && this.withdrawn(playerId)
                                || ParticipantRole.SPECTATOR.name().equals(reported)
                                        && owner.spectators().removed(playerId));
            if (owner.state() != MatchState.ROUTING)
                return CompletableFuture.completedFuture(
                        owner.state() == MatchState.COUNTDOWN
                                || owner.state() == MatchState.RUNNING);
            if (role == ParticipantRole.PLAYER) this.arrive(playerId);
        }
        return flushRemovalsAndCommit();
    }

    // Core and Worker share a serial command stream. XADD of every removal must complete
    // before START_COMMIT, and the Worker independently checks its live roster on receipt.
    CompletionStage<Boolean> flushRemovalsAndCommit() {
        synchronized (owner) {
            var state = owner.state();
            if (state == MatchState.CREATED
                    || state == MatchState.PREPARING
                    || state == MatchState.READY
                    || state.terminal()) return CompletableFuture.completedFuture(true);
            if (publishing != null) return publishing.minimalCompletionStage();
            var removal = this.nextRemoval();
            if (removal == null && (state != MatchState.ROUTING || !this.ready()))
                return CompletableFuture.completedFuture(true);
            var command =
                    removal != null
                            ? removal
                            : MatchMessages.command(
                                    manifest.matchId(),
                                    manifest.epoch(),
                                    MatchCommandType.START_COMMIT);
            var result = new CompletableFuture<Boolean>();
            publishing = result;
            try {
                owner.commands()
                        .publishCommand(command.withSlot(manifest.slotId()))
                        .thenCompose(
                                ignored ->
                                        owner.scheduler()
                                                .supplyGlobal(() -> commandPublished(removal)))
                        .thenCompose(stage -> stage)
                        .whenComplete(
                                (success, failure) -> {
                                    synchronized (owner) {
                                        if (publishing == result) publishing = null;
                                    }
                                    if (failure == null) result.complete(success);
                                    else result.completeExceptionally(failure);
                                });
            } catch (RuntimeException failure) {
                publishing = null;
                result.completeExceptionally(failure);
            }
            return result.minimalCompletionStage();
        }
    }

    /** Stage transitions refresh live scoreboards and must never run on the Redis I/O thread. */
    private CompletionStage<Boolean> commandPublished(MatchCommand removal) {
        synchronized (owner) {
            if (owner.state().terminal()) return CompletableFuture.completedFuture(true);
            if (removal != null) this.published();
            else if (owner.state() == MatchState.ROUTING) {
                owner.markCountdown();
            }
            publishing = null;
            return flushRemovalsAndCommit();
        }
    }

    private void logTestRoute(
            String stage, PlayerRoute route, int sequence, int total, String detail) {
        if (!manifest.runMode().test()) return;
        owner.plugin()
                .getLogger()
                .info(
                        "TEST_ROUTE match="
                                + manifest.matchId()
                                + " epoch="
                                + manifest.epoch()
                                + " seq="
                                + sequence
                                + "/"
                                + total
                                + " player="
                                + route.playerId()
                                + " role="
                                + route.role()
                                + " target="
                                + route.serverName()
                                + " stage="
                                + stage
                                + (detail.isBlank() ? "" : " " + detail)
                                + " atMs="
                                + System.currentTimeMillis());
    }

    CompletionStage<Boolean> onPlayerLeft(MatchEvent event) {
        if ("spectator-leave".equals(event.attributes().get("intent"))) {
            UUID id = UUID.fromString(RemoteWorldMatch.required(event, "playerId"));
            return owner.spectators()
                    .leave(
                            event,
                            id,
                            () ->
                                    owner.plugin()
                                            .getGameManager()
                                            .getSpectatorManager()
                                            .routes()
                                            .clear(id, owner.instance()));
        }
        if (!"voluntary".equals(event.attributes().get("intent")))
            return CompletableFuture.completedFuture(true);
        UUID playerId = UUID.fromString(RemoteWorldMatch.required(event, "playerId"));
        // On redelivery the party may already be detached. Drain the saved command again.
        return owner.removeParticipants(
                owner.plugin().getDailyManager().leaveActiveFromRemote(owner.instance(), playerId));
    }

    CompletableFuture<Boolean> detachPublication() {
        var active = publishing;
        publishing = null;
        return active;
    }

    boolean routingExpired(long now, long limit) {
        return routingSince != 0 && now - routingSince >= limit;
    }
}
