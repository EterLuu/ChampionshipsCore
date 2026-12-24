package ink.ziip.championshipscore.games.world.execution;

import ink.ziip.championshipscore.core.command.MainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.world.execution.control.FormalTransferGate;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerRoute;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;

import org.jetbrains.annotations.Nullable;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.stream.Collectors;

/** Live player admissions only. The immutable manifest remains the scoring authority. */
final class RemoteWorldSeats {
    private static final long GATE_INTERVAL_TICKS = 10L;
    private static final long COMMIT_RETRY_MILLIS = 2_000L;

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
    private final LongSupplier clock;
    private CompletableFuture<Boolean> publishing;
    private long routingSince;

    /** Formal runs only. Created with ROUTING and released exactly once by its verdict. */
    private FormalTransferGate gate;

    private long releasedAt;
    private boolean gateAborted;
    private long commitRetryAt;

    RemoteWorldSeats(RemoteWorldMatch owner) {
        this(owner, System::currentTimeMillis);
    }

    RemoteWorldSeats(RemoteWorldMatch owner, LongSupplier clock) {
        this.owner = owner;
        this.clock = clock;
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
        if (gate != null) return gate.missing();
        return players.values().stream()
                .filter(seat -> !seat.arrived && required(seat.player))
                .map(seat -> seat.player.uuid())
                .toList();
    }

    /** A gated match starts only on the gate's verdict, which also owns the publication retry. */
    synchronized boolean ready() {
        return !players.isEmpty()
                && removals.isEmpty()
                && (gate == null ? pending().isEmpty() : releasedAt != 0);
    }

    synchronized boolean gated() {
        return gate != null;
    }

    /** Whether the transfer gate, rather than the reconnect path, will route this player. */
    boolean claimReconnect(UUID id) {
        synchronized (owner) {
            var state = owner.state();
            return gate != null
                    && !gateAborted
                    && (state == MatchState.ROUTING
                            || state == MatchState.COUNTDOWN
                            || state == MatchState.RUNNING)
                    && (releasedAt == 0 || gate.active())
                    && gate.reconnected(id, clock.getAsLong());
        }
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
        if (gate != null) gate.withdrawn(ids);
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
                routingSince = clock.getAsLong();
                owner.markReady();
            }
            String retained = event.attributes().getOrDefault("retainedPlayers", "");
            if (!retained.isBlank())
                for (String id : retained.split(",")) {
                    UUID uuid = UUID.fromString(id);
                    this.retain(uuid);
                }
            owner.markRouting();
            if (!manifest.runMode().test() && manifest.runMode() != MatchRunMode.DAILY)
                gate = openGate();
        }
        owner.spectators().ready();
        if (gated()) {
            tickGate();
            return flushRemovalsAndCommit();
        }
        dispatchRoutes(routes(this::route), 0);
        // Only PLAYER_ARRIVED satisfies a required seat. A proxy write may fail or never reply.
        return flushRemovalsAndCommit();
    }

    private List<PlayerRoute> routes(Predicate<PlayerSnapshot> selected) {
        return manifest.participants().stream()
                .filter(selected)
                .filter(
                        player ->
                                player.requiredAtStart()
                                        || owner.plugin().getServer().getPlayer(player.uuid())
                                                != null)
                .map(
                        player ->
                                new PlayerRoute(
                                        player.uuid(),
                                        manifest.matchId(),
                                        manifest.epoch(),
                                        owner.workerServer(),
                                        player.role(),
                                        clock.getAsLong() + 120_000L))
                .toList();
    }

    /** Players already offline at READY keep their ordinary reconnect path and are not awaited. */
    private FormalTransferGate openGate() {
        Map<UUID, Integer> expected = new LinkedHashMap<>();
        Set<UUID> present = new HashSet<>();
        for (var seat : players.values()) {
            UUID id = seat.player.uuid();
            if (seat.retained) present.add(id);
            else if (!onCore(id)) continue;
            expected.put(id, seat.player.teamId());
        }
        return new FormalTransferGate(
                expected, present, FormalTransferGate.Limits.configured(), routingSince);
    }

    private boolean onCore(UUID id) {
        return owner.plugin().getServer().getPlayer(id) != null;
    }

    /** One pacing step on the server thread. Proxy writes happen outside the match monitor. */
    private void tickGate() {
        FormalTransferGate.Step step;
        boolean released = false;
        boolean aborted;
        boolean commit;
        long now = clock.getAsLong();
        synchronized (owner) {
            var state = owner.state();
            if (gateAborted
                    || state.terminal()
                    || state == MatchState.SETTLING
                    || state == MatchState.FINISHED) return;
            step = gate.tick(now, this::onCore);
            if (releasedAt == 0) {
                switch (step.verdict()) {
                    case START, START_SHORT -> {
                        releasedAt = now;
                        released = true;
                    }
                    case ABORT -> gateAborted = true;
                    case WAIT -> {}
                }
            }
            aborted = gateAborted;
            commit = releasedAt != 0 && state == MatchState.ROUTING && now >= commitRetryAt;
        }
        if (aborted) {
            // The manager's watchdog fails the match with the recorded reason.
            logTransfer(Level.WARNING, "shortfall");
            return;
        }
        for (UUID id : step.route()) routeAttempt(id, gate.routeExpiry(now));
        if (released) {
            logTransfer(Level.INFO, step.verdict().name());
            if (step.verdict() == FormalTransferGate.Verdict.START_SHORT) notifyShortStart();
            dispatchRoutes(routes(player -> player.role() == ParticipantRole.SPECTATOR), 0);
        }
        if (commit)
            flushRemovalsAndCommit()
                    .whenComplete(
                            (ignored, failure) -> {
                                if (failure != null) deferCommit(failure);
                            });
        // Keep running until START_COMMIT is published and every late transfer is resolved.
        synchronized (owner) {
            if (owner.state() != MatchState.ROUTING && !gate.active()) return;
        }
        owner.scheduler().runGlobalLater(this::tickGate, GATE_INTERVAL_TICKS);
    }

    /** No Worker event redelivers this command, so a later tick has to publish it again. */
    private void deferCommit(Throwable failure) {
        synchronized (owner) {
            commitRetryAt = clock.getAsLong() + COMMIT_RETRY_MILLIS;
        }
        owner.plugin()
                .getLogger()
                .log(
                        Level.WARNING,
                        "Unable to publish START_COMMIT, retrying; match=" + manifest.matchId(),
                        failure);
    }

    private void routeAttempt(UUID id, long expiry) {
        var route =
                new PlayerRoute(
                        id,
                        manifest.matchId(),
                        manifest.epoch(),
                        owner.workerServer(),
                        ParticipantRole.PLAYER,
                        expiry);
        if (!routeCurrent(route)) return;
        // A rejected or failed write simply lets the attempt expire and be retried.
        try {
            owner.router()
                    .route(route, () -> routeCurrent(route))
                    .whenComplete(
                            (receipt, failure) -> {
                                if (failure != null) logFailedRoute(id, failure.toString());
                                else if (receipt != null && !receipt.accepted())
                                    logFailedRoute(id, receipt.detail());
                            });
        } catch (RuntimeException failure) {
            logFailedRoute(id, failure.toString());
        }
    }

    private void logFailedRoute(UUID id, String detail) {
        owner.plugin()
                .getLogger()
                .warning(
                        "FORMAL_TRANSFER match="
                                + manifest.matchId()
                                + " player="
                                + id
                                + " stage=route-failed detail="
                                + detail);
    }

    private void logTransfer(Level level, String verdict) {
        List<UUID> missing;
        int expected;
        synchronized (owner) {
            missing = gate.missing();
            expected = gate.expected();
        }
        owner.plugin()
                .getLogger()
                .log(
                        level,
                        "FORMAL_TRANSFER match="
                                + manifest.matchId()
                                + " verdict="
                                + verdict
                                + " arrived="
                                + (expected - missing.size())
                                + "/"
                                + expected
                                + " missing="
                                + missing);
    }

    private void notifyShortStart() {
        Set<UUID> missing;
        int expected;
        synchronized (owner) {
            missing = Set.copyOf(gate.missing());
            expected = gate.expected();
        }
        String names =
                manifest.participants().stream()
                        .filter(player -> missing.contains(player.uuid()))
                        .map(PlayerSnapshot::username)
                        .collect(Collectors.joining(", "));
        String message =
                MessageConfig.codeText(
                        "admin.world.transfer.short-start",
                        expected - missing.size(),
                        expected,
                        names);
        for (var player : owner.plugin().getServer().getOnlinePlayers())
            if (player.hasPermission(MainCommand.ADMIN_PERMISSION))
                CoreMessages.sendAdminInfo(player, message);
    }

    private void dispatchRoutes(List<PlayerRoute> routes, int start) {
        int end = RemoteWorldMatch.windowEnd(start, routes.size(), manifest.runMode().test());
        for (int i = start; i < end; i++) {
            var route = routes.get(i);
            if (owner.state().terminal() || route.expiredAt(clock.getAsLong())) return;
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
                    && !route.expiredAt(clock.getAsLong())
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
            // Late arrivals after a short start must stop their own background retries.
            if (gate != null && role == ParticipantRole.PLAYER)
                gate.arrived(playerId, clock.getAsLong());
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

    /**
     * A gated pass owns its deadlines. Once released, only an unpublished START_COMMIT can expire.
     */
    @Nullable
    synchronized String routingFailure(long now, long limit) {
        if (gateAborted) return "formal-arrival-shortfall";
        long since = gate == null ? routingSince : releasedAt;
        return since != 0 && now - since >= limit ? "arrival-timeout" : null;
    }
}
