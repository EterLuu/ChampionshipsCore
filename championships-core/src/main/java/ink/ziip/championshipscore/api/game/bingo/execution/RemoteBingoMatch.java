package ink.ziip.championshipscore.api.game.bingo.execution;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.daily.DailyRecordType;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.PointSubmission;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.bingo.engine.BingoScoringEngine;
import ink.ziip.championshipscore.bingo.engine.PlayerAward;
import ink.ziip.championshipscore.bingo.engine.ScoringDecision;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.DeterministicIds;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchMessages;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerRoute;
import ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher;
import ink.ziip.championshipscore.protocol.transport.PlayerRoutingGateway;
import ink.ziip.championshipscore.protocol.transport.RouteReceipt;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Core-side authoritative replay and lifecycle for one remote execution. */
final class RemoteBingoMatch {
    /** Keep a full Event roster from opening all proxy backend handshakes in one tick. */
    private static final int ROUTE_BATCH_SIZE = 1;

    private static final long ROUTE_BATCH_DELAY_TICKS = 10L;

    private final ChampionshipsCore plugin;
    private final MatchManifest manifest;
    private final RemoteBingoInstance instance;
    private final RemoteBingoRounds.Handoff previousRound;
    private final MatchCommandPublisher commands;
    private final PlayerRoutingGateway router;
    private final String workerServer;
    private final BingoScoringEngine scoring;
    private final PlatformScheduler scheduler;
    private final MatchStateMachine lifecycle = new MatchStateMachine();
    private final RemoteBingoSeats seats;
    private CompletableFuture<Boolean> publishing;
    private final Set<UUID> addedSpectators = new HashSet<>();
    private final Set<UUID> removedSpectators = new HashSet<>();
    private final List<PendingAward> pendingAwards = new ArrayList<>();
    private final Map<UUID, SpectatorCommand> spectatorAddAcks = new ConcurrentHashMap<>();
    private final Map<UUID, SpectatorCommand> spectatorRemoveAcks = new ConcurrentHashMap<>();

    private final CompletableFuture<Void> terminal = new CompletableFuture<>();
    private final CompletableFuture<Void> resourcesReleased = new CompletableFuture<>();
    private boolean abortRequested;
    private boolean releaseAcknowledged;
    private boolean workerReadyObserved;
    private boolean testAdmissionRejected;
    private boolean normalStopRequested;
    private long lastEventSeq;

    private record Delivery(MatchEvent event, CompletableFuture<Boolean> result) {}

    private Delivery applyingEvent;
    private long lastActivityMillis = System.currentTimeMillis();

    /** Latest worker heartbeat online count; -1 means no valid heartbeat has arrived yet. */
    private int remoteOnlineParticipantCount = -1;

    RemoteBingoMatch(
            ChampionshipsCore plugin,
            MatchManifest manifest,
            RemoteBingoInstance instance,
            MatchCommandPublisher commands,
            PlayerRoutingGateway router,
            String workerServer,
            RemoteBingoRounds.Handoff previousRound) {
        this.previousRound = previousRound;
        this.plugin = plugin;
        this.manifest = manifest;
        seats = new RemoteBingoSeats(manifest);
        this.instance = instance;
        this.commands = commands;
        this.router = router;
        this.workerServer = workerServer;
        this.scoring = new BingoScoringEngine(manifest);
        this.scheduler = new PlatformScheduler(plugin);
    }

    RemoteBingoRounds.Handoff previousRound() {
        return previousRound;
    }

    MatchManifest manifest() {
        return manifest;
    }

    RemoteBingoInstance instance() {
        return instance;
    }

    synchronized MatchState state() {
        return lifecycle.state();
    }

    synchronized List<UUID> pendingArrivalPlayers() {
        return seats.pending();
    }

    CompletableFuture<Void> terminalFuture() {
        return terminal.copy();
    }

    CompletableFuture<Void> resourcesReleasedFuture() {
        return resourcesReleased;
    }

    boolean resourcesReleased() {
        return resourcesReleased.isDone() && !resourcesReleased.isCompletedExceptionally();
    }

    synchronized boolean markAbortRequested() {
        if (abortRequested) return false;
        abortRequested = true;
        return true;
    }

    CompletionStage<Void> publishAbort(String reason) {
        CompletionStage<Void> sent;
        try {
            sent = commands.publishCommand(abortCommand(reason)).thenApply(receipt -> null);
        } catch (RuntimeException failure) {
            sent = CompletableFuture.failedFuture(failure);
        }
        return sent.whenComplete(
                (ignored, failure) -> {
                    if (failure != null) {
                        synchronized (this) {
                            abortRequested = false;
                        }
                    }
                });
    }

    void confirmResourcesReleased() {
        synchronized (this) {
            if (!releaseAcknowledged)
                throw new IllegalStateException("Worker release was not acknowledged");
        }
        resourcesReleased.complete(null);
    }

    synchronized boolean markNormalStopRequested() {
        if (normalStopRequested) return false;
        normalStopRequested = true;
        return true;
    }

    synchronized void markPreparing() {
        if (lifecycle.state() == MatchState.CREATED) lifecycle.transitionTo(MatchState.PREPARING);
    }

    /**
     * Claim the next delivery before dispatch. A local stop can then drain that exact delivery even
     * if Bukkit cancels the queued task or its asynchronous continuation during shutdown.
     */
    CompletionStage<Boolean> apply(MatchEvent event) {
        Delivery delivery;
        boolean terminal;
        synchronized (this) {
            if (event.seq() <= lastEventSeq) return CompletableFuture.completedFuture(true);
            if (event.seq() != lastEventSeq + 1) return CompletableFuture.completedFuture(false);
            if (applyingEvent != null)
                return applyingEvent.event().messageId().equals(event.messageId())
                        ? applyingEvent.result().minimalCompletionStage()
                        : CompletableFuture.completedFuture(false);
            if (event.type() == MatchEventType.READY) workerReadyObserved = true;
            if (event.type() == MatchEventType.PREPARE_FAILED)
                testAdmissionRejected =
                        manifest.runMode().test()
                                && !workerReadyObserved
                                && "test-disabled".equals(event.attributes().get("reason"));
            terminal = lifecycle.state().terminal();
            applyingEvent = delivery = new Delivery(event, new CompletableFuture<>());
        }
        try {
            // Once terminal, only RELEASED has a remaining effect. Neither sequencing nor the
            // release barrier needs the Bukkit scheduler, which may already be disabled.
            if (terminal) drain(delivery);
            else
                scheduler
                        .supplyGlobal(() -> applyNext(delivery))
                        .thenCompose(stage -> stage)
                        .whenComplete((success, failure) -> complete(delivery, success, failure));
        } catch (RuntimeException failure) {
            complete(delivery, false, failure);
        }
        return delivery.result().minimalCompletionStage();
    }

    private void drain(Delivery delivery) {
        boolean accepted;
        synchronized (this) {
            if (applyingEvent != delivery) return;
            accepted =
                    delivery.event().type() != MatchEventType.RELEASED
                            || acknowledgeRelease(delivery.event());
        }
        complete(delivery, accepted, null);
    }

    private void complete(Delivery delivery, Boolean success, Throwable failure) {
        synchronized (this) {
            if (applyingEvent != delivery) return;
            if (failure == null && Boolean.TRUE.equals(success)) {
                lastEventSeq = delivery.event().seq();
                lastActivityMillis = System.currentTimeMillis();
            }
            applyingEvent = null;
        }
        if (failure != null) delivery.result().completeExceptionally(failure);
        else delivery.result().complete(success);
    }

    private CompletionStage<Boolean> applyNext(Delivery delivery) {
        MatchEvent event = delivery.event();
        synchronized (this) {
            if (applyingEvent != delivery || lifecycle.state().terminal())
                return delivery.result().minimalCompletionStage();
        }
        return switch (event.type()) {
            case READY -> onReady(event);
            case PLAYER_ARRIVED -> onPlayerArrived(event);
            case SPECTATOR_ADDED -> completed(() -> acknowledgeSpectator(event, spectatorAddAcks));
            case SPECTATOR_REMOVED ->
                    completed(() -> acknowledgeSpectator(event, spectatorRemoveAcks));
            case STARTED -> completed(this::markStarted);
            case TASK_COMPLETED -> completed(() -> applyCompletion(event));
            case FINISHED -> finish(event);
            case PREPARE_FAILED, FAILED, ABORTED -> completed(this::abort);
            case PLAYER_LEFT -> onPlayerLeft(event);
            case HEARTBEAT -> completed(() -> applyHeartbeat(event));
            case RELEASED -> completed(() -> acknowledgeRelease(event));
        };
    }

    private synchronized boolean acknowledgeRelease(MatchEvent event) {
        String worlds = event.attributes().getOrDefault("worlds", "");
        boolean unclaimed =
                "unclaimed".equals(worlds) && testAdmissionRejected && !workerReadyObserved;
        if (!manifest.runMode().test()
                || !state().terminal()
                || (!Set.of("reused", "reset").contains(worlds) && !unclaimed)) return false;
        releaseAcknowledged = true;
        return true;
    }

    private CompletionStage<Boolean> onReady(MatchEvent event) {
        synchronized (this) {
            if (lifecycle.state() != MatchState.ROUTING
                    && lifecycle.state() != MatchState.PREPARING
                    && lifecycle.state() != MatchState.READY) {
                return CompletableFuture.completedFuture(false);
            }
            String hash = event.attributes().get("configHash");
            if (!manifest.configHash().equals(hash)) {
                throw new IllegalStateException("Worker prepared a different Bingo config hash");
            }
            if (lifecycle.state() == MatchState.ROUTING) return flushRemovalsAndCommit();
            if (lifecycle.state() == MatchState.PREPARING) {
                lifecycle.transitionTo(MatchState.READY);
                instance.markReady();
            }
            String retained = event.attributes().getOrDefault("retainedPlayers", "");
            if (!retained.isBlank())
                for (String id : retained.split(",")) {
                    UUID uuid = UUID.fromString(id);
                    seats.retain(uuid);
                }
        }
        long expires = System.currentTimeMillis() + 120_000L;
        List<ink.ziip.championshipscore.protocol.PlayerSnapshot> routedParticipants =
                manifest.participants().stream()
                        .filter(
                                player ->
                                        seats.route(player)
                                                && roleOf(player.uuid()) == player.role()
                                                && (player.requiredAtStart()
                                                        || plugin.getServer()
                                                                        .getPlayer(player.uuid())
                                                                != null))
                        .toList();
        List<PlayerRoute> routes =
                routedParticipants.stream()
                        .map(
                                player ->
                                        new PlayerRoute(
                                                player.uuid(),
                                                manifest.matchId(),
                                                manifest.epoch(),
                                                workerServer,
                                                player.role(),
                                                expires))
                        .toList();
        CompletionStage<List<RouteReceipt>> routing =
                manifest.runMode().test()
                        ? routeParticipantsInBatches(routes)
                        : routeParticipantsAtOnce(routes, routedParticipants);
        return routing.thenCompose(
                receipts -> {
                    for (int index = 0; index < receipts.size(); index++) {
                        RouteReceipt receipt = receipts.get(index);
                        if (!receipt.accepted() && seats.required(routedParticipants.get(index)))
                            return CompletableFuture.completedFuture(false);
                    }
                    synchronized (this) {
                        if (lifecycle.state() == MatchState.READY)
                            lifecycle.transitionTo(MatchState.ROUTING);
                    }
                    return flushRemovalsAndCommit();
                });
    }

    private CompletionStage<List<RouteReceipt>> routeParticipantsInBatches(
            List<PlayerRoute> routes) {
        CompletableFuture<List<RouteReceipt>> result = new CompletableFuture<>();
        routeParticipantBatch(routes, 0, new ArrayList<>(), result);
        return result;
    }

    private CompletionStage<RouteReceipt> routeIfCurrent(PlayerRoute route) {
        return router.route(
                route, () -> !state().terminal() && roleOf(route.playerId()) == route.role());
    }

    private CompletionStage<List<RouteReceipt>> routeParticipantsAtOnce(
            List<PlayerRoute> routes,
            List<ink.ziip.championshipscore.protocol.PlayerSnapshot> routedParticipants) {
        List<CompletionStage<RouteReceipt>> pending = new ArrayList<>(routes.size());
        for (int index = 0; index < routes.size(); index++) {
            PlayerRoute route = routes.get(index);
            if (seats.required(routedParticipants.get(index))) {
                pending.add(routeIfCurrent(route));
            } else {
                // A player leaving while the worker is prepared does not stop a roster-based
                // round. The registered participant may still join later using normal routing.
                RouteReceipt skipped =
                        new RouteReceipt(route.playerId(), route.serverName(), false, "optional");
                try {
                    pending.add(routeIfCurrent(route).exceptionally(failure -> skipped));
                } catch (RuntimeException failure) {
                    pending.add(CompletableFuture.completedFuture(skipped));
                }
            }
        }
        CompletableFuture<?>[] futures =
                pending.stream()
                        .map(CompletionStage::toCompletableFuture)
                        .toArray(CompletableFuture[]::new);
        return CompletableFuture.allOf(futures)
                .thenApply(
                        ignored ->
                                pending.stream()
                                        .map(stage -> stage.toCompletableFuture().join())
                                        .toList());
    }

    private void routeParticipantBatch(
            List<PlayerRoute> routes,
            int offset,
            List<RouteReceipt> receipts,
            CompletableFuture<List<RouteReceipt>> result) {
        if (result.isDone()) return;
        if (offset >= routes.size()) {
            result.complete(List.copyOf(receipts));
            return;
        }
        int end = Math.min(routes.size(), offset + ROUTE_BATCH_SIZE);
        List<CompletableFuture<RouteReceipt>> batch = new ArrayList<>(end - offset);
        for (int index = offset; index < end; index++) {
            PlayerRoute route = routes.get(index);
            int sequence = index + 1;
            logTestRoute("dispatch", route, sequence, routes.size(), "");
            try {
                CompletableFuture<RouteReceipt> routed =
                        routeIfCurrent(route).toCompletableFuture();
                routed.whenComplete(
                        (receipt, failure) -> {
                            if (failure != null) {
                                logTestRoute(
                                        "route-failed",
                                        route,
                                        sequence,
                                        routes.size(),
                                        failure.getClass().getSimpleName());
                            } else {
                                logTestRoute(
                                        "route-receipt",
                                        route,
                                        sequence,
                                        routes.size(),
                                        "accepted="
                                                + receipt.accepted()
                                                + " detail="
                                                + receipt.detail());
                            }
                        });
                batch.add(routed);
            } catch (RuntimeException failure) {
                result.completeExceptionally(failure);
                return;
            }
        }
        CompletableFuture.allOf(batch.toArray(CompletableFuture[]::new))
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure != null) {
                                result.completeExceptionally(failure);
                                return;
                            }
                            batch.forEach(future -> receipts.add(future.join()));
                            if (end >= routes.size()) {
                                result.complete(List.copyOf(receipts));
                            } else {
                                if (manifest.runMode().test()) {
                                    plugin.getLogger()
                                            .info(
                                                    "TEST_ROUTE match="
                                                            + manifest.matchId()
                                                            + " epoch="
                                                            + manifest.epoch()
                                                            + " stage=next-batch-wait nextSeq="
                                                            + (end + 1)
                                                            + "/"
                                                            + routes.size()
                                                            + " delayTicks="
                                                            + ROUTE_BATCH_DELAY_TICKS
                                                            + " atMs="
                                                            + System.currentTimeMillis());
                                }
                                scheduler.runGlobalLater(
                                        () -> routeParticipantBatch(routes, end, receipts, result),
                                        ROUTE_BATCH_DELAY_TICKS);
                            }
                        });
    }

    private CompletionStage<Boolean> onPlayerArrived(MatchEvent event) {
        UUID playerId;
        try {
            playerId = UUID.fromString(required(event, "playerId"));
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid PLAYER_ARRIVED event", invalid);
        }
        if (manifest.runMode().test()) {
            plugin.getLogger()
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
        synchronized (this) {
            var role = roleOf(playerId);
            // Delayed arrivals for retired seats are consumed without reviving the admission.
            String reported = event.attributes().get("role");
            if (role == null || !role.name().equals(reported))
                return CompletableFuture.completedFuture(
                        ParticipantRole.PLAYER.name().equals(reported) && seats.withdrawn(playerId)
                                || ParticipantRole.SPECTATOR.name().equals(reported)
                                        && removedSpectators.contains(playerId));
            if (lifecycle.state() != MatchState.ROUTING)
                return CompletableFuture.completedFuture(
                        lifecycle.state() == MatchState.COUNTDOWN
                                || lifecycle.state() == MatchState.RUNNING);
            if (role == ParticipantRole.PLAYER) seats.arrive(playerId);
        }
        return flushRemovalsAndCommit();
    }

    // Core and Worker share a serial command stream. XADD of every removal must complete
    // before START_COMMIT, and the Worker independently checks its live roster on receipt.
    private synchronized CompletionStage<Boolean> flushRemovalsAndCommit() {
        var state = lifecycle.state();
        if (state == MatchState.CREATED
                || state == MatchState.PREPARING
                || state == MatchState.READY
                || state.terminal()) return CompletableFuture.completedFuture(true);
        if (publishing != null) return publishing.minimalCompletionStage();
        var removal = seats.nextRemoval();
        if (removal == null && (state != MatchState.ROUTING || !seats.ready()))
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
            commands.publishCommand(command)
                    .thenCompose(ignored -> scheduler.supplyGlobal(() -> commandPublished(removal)))
                    .thenCompose(stage -> stage)
                    .whenComplete(
                            (success, failure) -> {
                                synchronized (this) {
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

    /** Stage transitions refresh live scoreboards and must never run on the Redis I/O thread. */
    private synchronized CompletionStage<Boolean> commandPublished(MatchCommand removal) {
        if (lifecycle.state().terminal()) return CompletableFuture.completedFuture(true);
        if (removal != null) seats.published();
        else if (lifecycle.state() == MatchState.ROUTING) {
            lifecycle.transitionTo(MatchState.COUNTDOWN);
            instance.markCountdown();
        }
        publishing = null;
        return flushRemovalsAndCommit();
    }

    private void logTestRoute(
            String stage, PlayerRoute route, int sequence, int total, String detail) {
        if (!manifest.runMode().test()) return;
        plugin.getLogger()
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

    private CompletionStage<Boolean> onPlayerLeft(MatchEvent event) {
        if ("spectator-leave".equals(event.attributes().get("intent"))) {
            UUID id = UUID.fromString(required(event, "playerId"));
            synchronized (this) {
                if (roleOf(id) != ParticipantRole.SPECTATOR && !removedSpectators.contains(id))
                    return CompletableFuture.completedFuture(true);
                forgetSpectator(id);
            }

            plugin.getGameManager().getSpectatorManager().routes().clear(id, instance);
            // Clear Core ownership before the Worker returns the viewer. Waiting for its
            // SPECTATOR_REMOVED acknowledgement here would block the same ordered event stream.
            var command =
                    MatchMessages.command(
                            manifest.matchId(),
                            manifest.epoch(),
                            MatchCommandType.REMOVE_SPECTATOR,
                            Map.of(
                                    "playerId",
                                    id.toString(),
                                    "requestId",
                                    event.messageId().toString()),
                            Clock.systemUTC());
            return commands.publishCommand(command).thenApply(ignored -> true);
        }
        if (!"voluntary".equals(event.attributes().get("intent")))
            return CompletableFuture.completedFuture(true);
        UUID playerId = UUID.fromString(required(event, "playerId"));
        // On redelivery the party may already be detached. Drain the saved command again.
        return removeParticipants(
                plugin.getDailyManager().leaveActiveFromRemote(instance, playerId));
    }

    private boolean markStarted() {
        synchronized (this) {
            if (lifecycle.state() != MatchState.COUNTDOWN) return false;
            lifecycle.transitionTo(MatchState.RUNNING);
            instance.markStarted();
            return true;
        }
    }

    private boolean applyCompletion(MatchEvent event) {
        synchronized (this) {
            if (lifecycle.state() != MatchState.RUNNING) return false;
        }
        ScoringDecision decision = scoring.apply(MatchMessages.completionObservation(event));
        if (!decision.accepted()) return true;
        for (PlayerAward award : decision.awards()) {
            instance.applyAward(award.playerId(), award.points());
            pendingAwards.add(new PendingAward(decision.observation().seq(), award));
        }
        if (instance.getRunMode() == GameRunMode.DAILY) {
            boolean cooperative = manifest.scoring().variant().remix() == BingoRemix.COOP;
            for (var snapshot : manifest.teams()) {
                int progressedTeamId = snapshot.id();
                if (!cooperative && progressedTeamId != decision.observation().teamId()) continue;
                Set<UUID> members = Set.copyOf(snapshot.members());
                ChampionshipTeam team =
                        instance.getGameTeams().stream()
                                .filter(candidate -> candidate.getMembers().equals(members))
                                .findFirst()
                                .orElse(null);
                if (team == null) continue;
                long durationMillis = decision.observation().observedGameTick() * 50L;
                int completed = scoring.completedCount(progressedTeamId);
                int firsts = scoring.firstClaimCount(progressedTeamId);
                plugin.getDailyManager()
                        .statsManager()
                        .recordBingoProgress(
                                instance, team, decision.completedLines(), completed, firsts);
                if (decision.completedLines() > 0) {
                    plugin.getDailyManager()
                            .statsManager()
                            .recordTeamMilestone(
                                    instance,
                                    team,
                                    DailyRecordType.BINGO_FIRST_LINE,
                                    durationMillis,
                                    decision.observation().playerId());
                }
                if (completed >= manifest.deck().base().size()) {
                    plugin.getDailyManager()
                            .statsManager()
                            .recordTeamMilestone(
                                    instance,
                                    team,
                                    DailyRecordType.BINGO_FULL_CARD,
                                    durationMillis,
                                    decision.observation().playerId());
                }
            }
        }
        return true;
    }

    private synchronized CompletionStage<Boolean> finish(MatchEvent event) {
        // Order the last score submission with abortLocally, including late Redis deliveries.
        if (lifecycle.state() != MatchState.RUNNING)
            return CompletableFuture.completedFuture(false);
        BingoResult local = scoring.result();
        if (!local.resultHash().equals(required(event, "resultHash"))) {
            throw new IllegalStateException(
                    "Worker/Core Bingo result hash mismatch for " + manifest.matchId());
        }
        List<PointSubmission> submissions = new ArrayList<>();
        if (instance.isFormalEventRun() || manifest.runMode().test()) {
            for (PendingAward pending : pendingAwards) {
                PlayerAward award = pending.award();
                UUID transactionId =
                        DeterministicIds.scoreTransaction(
                                manifest.matchId(),
                                manifest.epoch(),
                                pending.completionSeq(),
                                award.playerId(),
                                award.kind());
                submissions.add(
                        new PointSubmission(
                                transactionId,
                                award.playerId(),
                                null,
                                GameTypeEnum.Bingo,
                                instance.getGameConfig().getAreaName(),
                                manifest.matchId() + ":" + manifest.epoch(),
                                award.points()));
            }
        }
        return plugin.getRankManager()
                .addPlayerPointsBatch(submissions, instance.getExecutionContext())
                .thenCompose(
                        staged ->
                                staged
                                        ? scheduler.supplyGlobal(this::finishAccepted)
                                        : CompletableFuture.completedFuture(false));
    }

    private boolean finishAccepted() {
        synchronized (this) {
            if (lifecycle.state() != MatchState.RUNNING) return false;
            lifecycle.transitionTo(MatchState.SETTLING);
            lifecycle.transitionTo(MatchState.FINISHED);
            completeSpectatorAcks(false);
        }
        instance.completeFromRemote();
        terminal.complete(null);
        return true;
    }

    private boolean abort() {
        Delivery delivery;
        CompletableFuture<Boolean> publication;
        synchronized (this) {
            if (!lifecycle.state().terminal()) lifecycle.transitionTo(MatchState.ABORTED);
            delivery = applyingEvent;
            publication = publishing;
            publishing = null;
            completeSpectatorAcks(false);
        }
        if (delivery != null) drain(delivery);
        if (publication != null) publication.complete(true);
        terminal.complete(null);
        return true;
    }

    void abortLocally() {
        abort();
    }

    private void completeSpectatorAcks(boolean value) {
        spectatorAddAcks.values().forEach(command -> command.acknowledged().complete(value));
        spectatorRemoveAcks.values().forEach(command -> command.acknowledged().complete(value));
        spectatorAddAcks.clear();
        spectatorRemoveAcks.clear();
    }

    MatchCommand abortCommand(String reason) {
        var attributes = new java.util.HashMap<String, String>();
        attributes.put("reason", reason);
        if (manifest.runMode().test()) {
            String bots =
                    manifest.participants().stream()
                            .filter(
                                    player ->
                                            plugin.getPlayerManager()
                                                            .isEphemeralTestIdentity(player.uuid())
                                                    && (plugin.getTestSessionManager() == null
                                                            || !plugin.getTestSessionManager()
                                                                    .hasUsableReconnectLease(
                                                                            player.username(),
                                                                            player.uuid())))
                            .map(player -> player.uuid().toString())
                            .collect(java.util.stream.Collectors.joining(","));
            attributes.put("disconnectPlayers", bots);
        }
        return MatchMessages.command(
                manifest.matchId(),
                manifest.epoch(),
                MatchCommandType.ABORT,
                attributes,
                Clock.systemUTC());
    }

    MatchCommand forceEndCommand(String reason) {
        return MatchMessages.command(
                manifest.matchId(),
                manifest.epoch(),
                MatchCommandType.FORCE_END,
                Map.of("reason", reason),
                Clock.systemUTC());
    }

    synchronized CompletionStage<Boolean> removeParticipants(Set<UUID> players) {
        seats.withdraw(players);
        return flushRemovalsAndCommit();
    }

    CompletionStage<Boolean> addSpectator(
            UUID playerId,
            String username,
            double points,
            java.util.function.BooleanSupplier current) {
        synchronized (this) {
            if (lifecycle.state().terminal()) return CompletableFuture.completedFuture(false);
            removedSpectators.remove(playerId);
            addedSpectators.add(playerId);
        }
        MatchCommand add =
                spectatorCommand(
                        manifest.matchId(),
                        manifest.epoch(),
                        MatchCommandType.ADD_SPECTATOR,
                        Map.of(
                                "playerId",
                                playerId.toString(),
                                "username",
                                username,
                                "points",
                                Double.toString(points)));
        var pending = new SpectatorCommand(add.messageId(), new CompletableFuture<>());
        replaceSpectatorCommand(spectatorAddAcks, playerId, pending);
        return commands.publishCommand(add)
                .thenCompose(ignored -> pending.acknowledged().orTimeout(10, TimeUnit.SECONDS))
                .thenCompose(
                        accepted -> {
                            if (!accepted
                                    || spectatorAddAcks.get(playerId) != pending
                                    || roleOf(playerId) != ParticipantRole.SPECTATOR
                                    || !current.getAsBoolean())
                                return CompletableFuture.completedFuture(false);
                            return router.route(
                                            new PlayerRoute(
                                                    playerId,
                                                    manifest.matchId(),
                                                    manifest.epoch(),
                                                    workerServer,
                                                    ParticipantRole.SPECTATOR,
                                                    System.currentTimeMillis() + 120_000L),
                                            current)
                                    .thenApply(RouteReceipt::accepted);
                        })
                .whenComplete((ignored, failure) -> spectatorAddAcks.remove(playerId, pending));
    }

    CompletionStage<Boolean> removeSpectator(UUID playerId) {
        synchronized (this) {
            boolean frozenSpectator =
                    manifest.participants().stream()
                            .anyMatch(
                                    player ->
                                            player.uuid().equals(playerId)
                                                    && player.role() == ParticipantRole.SPECTATOR);
            if (!frozenSpectator && !addedSpectators.contains(playerId)) {
                return CompletableFuture.completedFuture(true);
            }
            forgetSpectator(playerId);
            if (lifecycle.state().terminal()) return CompletableFuture.completedFuture(true);
        }
        MatchCommand remove =
                spectatorCommand(
                        manifest.matchId(),
                        manifest.epoch(),
                        MatchCommandType.REMOVE_SPECTATOR,
                        Map.of("playerId", playerId.toString()));
        var pending = new SpectatorCommand(remove.messageId(), new CompletableFuture<>());
        replaceSpectatorCommand(spectatorRemoveAcks, playerId, pending);
        return commands.publishCommand(remove)
                .thenCompose(ignored -> pending.acknowledged().orTimeout(10, TimeUnit.SECONDS))
                .whenComplete((ignored, failure) -> spectatorRemoveAcks.remove(playerId, pending));
    }

    private synchronized void forgetSpectator(UUID playerId) {
        removedSpectators.add(playerId);
        addedSpectators.remove(playerId);
        var superseded = spectatorAddAcks.remove(playerId);
        if (superseded != null) superseded.acknowledged().complete(false);
    }

    static MatchCommand spectatorCommand(
            UUID matchId, long epoch, MatchCommandType type, Map<String, String> attributes) {
        // Redis retries reuse this command. A later join or leave is a new operation even when
        // every player attribute is identical to the earlier one.
        var request = new java.util.HashMap<>(attributes);
        request.put("requestId", UUID.randomUUID().toString());
        return MatchMessages.command(matchId, epoch, type, request, Clock.systemUTC());
    }

    private static void replaceSpectatorCommand(
            Map<UUID, SpectatorCommand> commands, UUID playerId, SpectatorCommand command) {
        var previous = commands.put(playerId, command);
        if (previous != null) previous.acknowledged().complete(false);
    }

    static boolean acknowledgeSpectator(MatchEvent event, Map<UUID, SpectatorCommand> commands) {
        UUID playerId = UUID.fromString(required(event, "playerId"));
        SpectatorCommand current = commands.get(playerId);
        if (current != null && current.id().toString().equals(event.attributes().get("commandId")))
            current.acknowledged().complete(true);
        return true;
    }

    record SpectatorCommand(UUID id, CompletableFuture<Boolean> acknowledged) {}

    synchronized boolean isDynamicSpectator(UUID id) {
        return addedSpectators.contains(id);
    }

    synchronized ParticipantRole roleOf(UUID playerId) {
        if (addedSpectators.contains(playerId)) return ParticipantRole.SPECTATOR;
        if (removedSpectators.contains(playerId)) return null;
        ParticipantRole frozen =
                manifest.participants().stream()
                        .filter(player -> player.uuid().equals(playerId))
                        .map(player -> player.role())
                        .findFirst()
                        .orElse(null);
        if (frozen == ParticipantRole.PLAYER && !seats.active(playerId)) return null;
        return frozen;
    }

    synchronized boolean heartbeatExpired(long nowMillis, long timeoutMillis) {
        return (lifecycle.state() == MatchState.COUNTDOWN
                        || lifecycle.state() == MatchState.RUNNING)
                && nowMillis - lastActivityMillis > timeoutMillis;
    }

    synchronized boolean allRemoteParticipantsOffline() {
        return remoteOnlineParticipantCount == 0;
    }

    private synchronized boolean applyHeartbeat(MatchEvent event) {
        String online = event.attributes().get("online");
        if (online == null) return true;
        try {
            int count = Integer.parseInt(online);
            if (count >= 0) remoteOnlineParticipantCount = count;
        } catch (NumberFormatException ignored) {
            // Keep accepting the heartbeat for liveness even if an older worker omits a valid
            // count.
        }
        return true;
    }

    private static CompletionStage<Boolean> completed(java.util.function.BooleanSupplier action) {
        return CompletableFuture.completedFuture(action.getAsBoolean());
    }

    private static String required(MatchEvent event, String key) {
        String value = event.attributes().get(key);
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("Missing event attribute " + key);
        return value;
    }

    private record PendingAward(long completionSeq, PlayerAward award) {}
}
