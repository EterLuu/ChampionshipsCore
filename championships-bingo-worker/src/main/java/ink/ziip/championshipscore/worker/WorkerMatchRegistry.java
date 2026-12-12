package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.bingo.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlayerProgressChecks;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamService;
import ink.ziip.championshipscore.platform.bukkit.text.PlayerPresentation;
import ink.ziip.championshipscore.protocol.BingoPresentation;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchMessages;
import ink.ziip.championshipscore.protocol.transport.DeliveryDisposition;
import ink.ziip.championshipscore.protocol.transport.InboundDelivery;
import ink.ziip.championshipscore.protocol.transport.MatchInboundMessage;

import net.kyori.adventure.text.Component;

import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.time.Clock;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/** Worker command dispatcher with match/epoch fencing and a single active-world ownership slot. */
final class WorkerMatchRegistry {
    private final Plugin plugin;
    private final WorkerConfig config;
    private final DurableEventOutbox events;
    private final WorkerReturnRouter returnRouter;
    private final WorkerWorldResetCoordinator worldReset;
    private final WorkerWorldController worlds;
    private final NativeTeamService nativeTeams;
    private final PlatformScheduler scheduler;
    private final Set<NamespacedKey> recipeKeys;
    private final Map<UUID, MatchManifest> manifests = new HashMap<>();
    private final PlayerProgressChecks progressChecks;
    private volatile WorkerMatchSession active;
    private volatile WorkerRoundHandoff handoff;
    private BingoPresentation latestPresentation;
    private boolean latestDaily;
    private boolean worldSlotConsumed;
    private final WorkerTestReleaseJournal testReleases;

    WorkerMatchRegistry(
            Plugin plugin,
            WorkerConfig config,
            DurableEventOutbox events,
            WorkerReturnRouter returnRouter,
            WorkerWorldController worlds,
            NativeTeamService nativeTeams) {
        this.plugin = plugin;
        this.config = config;
        this.events = events;
        this.returnRouter = returnRouter;
        this.worlds = worlds;
        this.nativeTeams = nativeTeams;
        this.scheduler = new PlatformScheduler(plugin);
        this.progressChecks = new PlayerProgressChecks(plugin);
        this.recipeKeys = loadRecipeKeys(plugin);
        try {
            testReleases =
                    new WorkerTestReleaseJournal(
                            plugin.getDataFolder().toPath().resolve("test-releases"));
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
        this.worldReset =
                config.allowWorldReuseWithoutReset()
                        ? null
                        : new WorkerWorldResetCoordinator(plugin, config);
    }

    CompletionStage<DeliveryDisposition> handle(InboundDelivery<MatchInboundMessage> delivery) {
        MatchInboundMessage message = delivery.payload();
        if (message instanceof MatchInboundMessage.Event) {
            return CompletableFuture.completedFuture(DeliveryDisposition.DEAD_LETTER);
        }
        if (message instanceof MatchInboundMessage.Manifest manifestMessage) {
            return scheduler
                    .supplyGlobal(() -> acceptManifest(manifestMessage.manifest()))
                    .thenApply(ignored -> DeliveryDisposition.ACK);
        }
        MatchCommand command = ((MatchInboundMessage.Command) message).command();
        return scheduler
                .supplyGlobal(() -> dispatch(command))
                .thenCompose(stage -> stage)
                .thenApply(
                        success -> success ? DeliveryDisposition.ACK : DeliveryDisposition.RETRY);
    }

    private synchronized boolean acceptManifest(MatchManifest manifest) {
        if (!config.workerId().equals(manifest.workerId())) {
            throw new IllegalArgumentException(
                    "Manifest targets a different worker: " + manifest.workerId());
        }
        MatchManifest known = manifests.get(manifest.matchId());
        if (known != null && manifest.epoch() < known.epoch()) return false;
        if (known != null && manifest.epoch() == known.epoch() && !known.equals(manifest)) {
            throw new IllegalArgumentException(
                    "Manifest changed without advancing its epoch: " + manifest.matchId());
        }
        manifests.put(manifest.matchId(), manifest);
        // Keep only the envelope needed to acknowledge a rejected start. Do not project its UI
        // or acquire worlds/players on a Worker which has not explicitly enabled game tests.
        if (manifest.runMode().test() && !config.testEnabled()) return true;
        latestPresentation = manifest.runtimeRules().presentation();
        latestDaily = manifest.runMode() == ink.ziip.championshipscore.protocol.MatchRunMode.DAILY;
        return true;
    }

    private CompletionStage<Boolean> dispatch(MatchCommand command) {
        var transfer = handoff;
        if (transfer != null
                && command.type() == ink.ziip.championshipscore.protocol.MatchCommandType.ABORT
                && transfer.matches(command)) return transfer.cancel();
        return switch (command.type()) {
            case PREPARE -> prepare(command);
            case START_COMMIT -> withActive(command, WorkerMatchSession::startCommit);
            case FORCE_END -> withActive(command, session -> session.finish("force-end"));
            case ABORT ->
                    disabledTest(command)
                            ? rejectDisabledTest(command)
                            : withActive(
                                    command,
                                    session ->
                                            session.abort(
                                                    command.attributes()
                                                            .getOrDefault("reason", "core-abort"),
                                                    parsePlayers(
                                                            command.attributes()
                                                                    .get("disconnectPlayers"))));
            case ADD_SPECTATOR ->
                    withActive(
                            command,
                            session ->
                                    session.addSpectator(
                                            UUID.fromString(command.attributes().get("playerId")),
                                            command.attributes()
                                                    .getOrDefault("username", "Spectator"),
                                            Double.parseDouble(
                                                    command.attributes()
                                                            .getOrDefault("points", "0")),
                                            command.messageId()));
            case REMOVE_SPECTATOR ->
                    withActive(
                            command,
                            session ->
                                    session.removeSpectator(
                                            UUID.fromString(command.attributes().get("playerId")),
                                            command.messageId()));
            case REMOVE_PARTICIPANTS ->
                    withActive(
                            command,
                            session ->
                                    session.removeParticipants(
                                            parsePlayers(command.attributes().get("players"))));
            case SHUTDOWN_WHEN_IDLE ->
                    CompletableFuture.completedFuture(
                            active == null || active.readyForReplacement());
        };
    }

    private synchronized CompletionStage<Boolean> prepare(MatchCommand command) {
        if (handoff != null) return CompletableFuture.completedFuture(false);
        MatchManifest manifest = manifests.get(command.matchId());
        if (manifest == null || manifest.epoch() != command.epoch()) {
            return CompletableFuture.completedFuture(false);
        }
        if (disabledTest(command)) return rejectDisabledTest(command);
        if (active != null) {
            if (active.matchId().equals(command.matchId()) && active.epoch() == command.epoch()) {
                return active.prepare();
            }
            if (active.awaitingEventSettlement()) {
                if (!active.canContinueEvent(manifest, command))
                    return CompletableFuture.completedFuture(false);
                var transfer = new WorkerRoundHandoff(active, createSession(manifest, command));
                handoff = transfer;
                return transfer.start(scheduler, failure -> commit(transfer, failure));
            }
            if (!active.readyForReplacement()) return CompletableFuture.completedFuture(false);
            active.departure().close();
        }
        return activate(createSession(manifest, command), false);
    }

    private synchronized CompletionStage<Boolean> commit(
            WorkerRoundHandoff transfer, Throwable failure) {
        if (handoff != transfer || active != transfer.previous())
            return CompletableFuture.completedFuture(false);
        try {
            if (failure == null && !transfer.cancelled()) return activate(transfer.next(), true);
            var release = transfer.previous().departure().release();
            if (failure == null) return release.thenApply(ignored -> true);
            plugin.getLogger()
                    .log(
                            java.util.logging.Level.SEVERE,
                            "Bingo round cleanup failed, returning roster",
                            failure);
            var rejected =
                    transfer.next()
                            .emit(
                                    MatchEventType.PREPARE_FAILED,
                                    Map.of("reason", "round-cleanup-failed"));
            return release.thenCombine(rejected, (ignored, event) -> true);
        } finally {
            handoff = null;
        }
    }

    private WorkerMatchSession createSession(MatchManifest manifest, MatchCommand command) {
        var next =
                new WorkerMatchSession(
                        plugin,
                        config,
                        manifest,
                        events,
                        returnRouter,
                        worlds,
                        nativeTeams,
                        worldReset == null ? () -> {} : worldReset::request,
                        testReleases,
                        this::activeSession);
        next.awaitCoreSettlement("true".equals(command.attributes().get("coreSettlement")));
        return next;
    }

    private CompletionStage<Boolean> activate(WorkerMatchSession next, boolean continuation) {
        progressChecks.clear();
        active = next;
        if (worldSlotConsumed && !continuation && !config.allowWorldReuseWithoutReset())
            return next.rejectPreparation("world-slot-requires-reset");
        worldSlotConsumed = true;
        try {
            return next.prepare();
        } catch (RuntimeException failure) {
            next.abort("preparation-exception");
            throw failure;
        }
    }

    private boolean disabledTest(MatchCommand command) {
        MatchManifest manifest = manifests.get(command.matchId());
        return !config.testEnabled()
                && manifest != null
                && manifest.epoch() == command.epoch()
                && manifest.runMode().test();
    }

    /** No match session or world ownership was created; retries retain deterministic event IDs. */
    private CompletionStage<Boolean> rejectDisabledTest(MatchCommand command) {
        var failed =
                MatchMessages.event(
                        command.matchId(),
                        command.epoch(),
                        1,
                        MatchEventType.PREPARE_FAILED,
                        Map.of("reason", "test-disabled"),
                        Clock.systemUTC());
        var released =
                MatchMessages.event(
                        command.matchId(),
                        command.epoch(),
                        2,
                        MatchEventType.RELEASED,
                        Map.of("worlds", "unclaimed"),
                        Clock.systemUTC());
        return events.publishEvent(failed)
                .thenCompose(ignored -> events.publishEvent(released))
                .thenApply(ignored -> true);
    }

    CompletionStage<Boolean> resumeTestReleases() {
        return scheduler
                .supplyGlobal(
                        () -> {
                            var ids = new java.util.LinkedHashMap<String, UUID>();
                            for (String name :
                                    java.util.List.of(
                                            config.overworld(), config.nether(), config.end())) {
                                var world = plugin.getServer().getWorld(name);
                                if (world == null)
                                    throw new IllegalStateException(
                                            "release recovery world missing: " + name);
                                ids.put(name, world.getUID());
                            }
                            return ids;
                        })
                .thenCompose(
                        ids -> {
                            try {
                                return testReleases.resume(ids, events);
                            } catch (java.io.IOException failure) {
                                return CompletableFuture.failedFuture(failure);
                            }
                        })
                .thenCompose(
                        count ->
                                scheduler.supplyGlobal(
                                        () -> {
                                            try {
                                                if (testReleases.pending().isEmpty()) return true;
                                                if (worldReset == null)
                                                    throw new IllegalStateException(
                                                            "A pending test release requires a real"
                                                                    + " world reset");
                                                plugin.getLogger()
                                                        .info(
                                                                "Test release awaits fresh worlds;"
                                                                    + " resuming reset handoff"
                                                                    + " before command admission");
                                                worldReset.request();
                                                return false;
                                            } catch (java.io.IOException failure) {
                                                throw new java.io.UncheckedIOException(failure);
                                            }
                                        }));
    }

    private synchronized CompletionStage<Boolean> withActive(
            MatchCommand command,
            java.util.function.Function<WorkerMatchSession, CompletionStage<Boolean>> action) {
        if (active == null
                || !active.matchId().equals(command.matchId())
                || active.epoch() != command.epoch()) {
            return CompletableFuture.completedFuture(false);
        }
        return action.apply(active);
    }

    void onJoin(Player player) {
        scheduler.runEntity(player, () -> player.discoverRecipes(recipeKeys));
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
            if (handoff != null && handoff.next().owns(player.getUniqueId())) {
                returnRouter.cancel(player.getUniqueId());
                return;
            }
        }
        if (session != null && session.owns(player.getUniqueId())) {
            returnRouter.cancel(player.getUniqueId());
            var id = player.getUniqueId();
            var expected = session.participant(id);
            java.util.function.BooleanSupplier current =
                    () ->
                            expected != null
                                    && activeSession() == session
                                    && session.current(expected)
                                    && session.owns(id)
                                    && plugin.getServer().getPlayer(id) == player;
            CompletionStage<Boolean> admission = session.arrivals().admit(player, expected);
            if (session.testRun()) {
                // A Folia entity teleport can remain pending while a large TEST roster is
                // loading chunks. Return the player through the existing router so Core can
                // issue a fresh route instead of waiting for the match arrival timeout.
                admission = admission.toCompletableFuture().orTimeout(10L, TimeUnit.SECONDS);
            }
            admission.whenComplete(
                    (accepted, error) -> {
                        if (Boolean.TRUE.equals(accepted) || !current.getAsBoolean()) return;
                        if (error != null)
                            plugin.getLogger()
                                    .warning(
                                            "Unable to admit Bingo player "
                                                    + id
                                                    + ": "
                                                    + error.getMessage());
                        returnRouter.request(id, current);
                    });
            return;
        }
        var id = player.getUniqueId();
        java.util.function.BooleanSupplier unclaimed =
                () -> {
                    var owner = active;
                    var transfer = handoff;
                    return plugin.getServer().getPlayer(id) == player
                            && (owner == null || !owner.owns(id))
                            && (transfer == null || !transfer.next().owns(id));
                };
        scheduler.runEntity(
                player,
                () -> {
                    if (!unclaimed.getAsBoolean()) return;
                    ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService.clear(
                            player);
                    player.setGameMode(org.bukkit.GameMode.ADVENTURE);
                });
        // A proxy may reconnect a player to their last server. The worker is never a lobby: anyone
        // without live match ownership is immediately returned to Core, including after settlement.
        returnRouter.request(id, unclaimed);
    }

    void onQuit(Player player) {
        returnRouter.cancel(player.getUniqueId());
        progressChecks.cancel(player);
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.playerLeft(player);
    }

    void requestVoluntaryLeave(Player player, boolean spectatorOnly) {
        WorkerMatchSession session = activeSession();
        if (session == null) sendConfiguredMessage(player, "worker.play.leave.not-playing");
        else session.requestVoluntaryLeave(player, spectatorOnly);
    }

    /** Snapshot of the live match session, or {@code null} when none was ever prepared. */
    WorkerMatchSession activeSession() {
        return active;
    }

    /** Finishes the live match with a normal settlement, mirroring core's /cc game stop. */
    void requestAdminStop(CommandSender sender) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session == null || session.state().terminal()) {
            sendConfiguredMessage(sender, "worker.admin.stop.no-active-match");
            return;
        }
        String reason = "admin-stop:" + sender.getName();
        plugin.getLogger()
                .info("Admin match stop requested by " + sender.getName() + " (" + reason + ")");
        WorkerAdminStop.request(
                        task -> scheduler.runGlobal(task),
                        session::state,
                        () -> session.finish(reason),
                        () -> session.abort(reason))
                .whenComplete(
                        (stopped, failure) -> {
                            if (failure != null) {
                                plugin.getLogger()
                                        .log(
                                                java.util.logging.Level.SEVERE,
                                                "Admin match stop failed: " + reason,
                                                failure);
                                return;
                            }
                            Runnable feedback =
                                    () ->
                                            sendConfiguredMessage(
                                                    sender,
                                                    Boolean.TRUE.equals(stopped)
                                                            ? "worker.admin.stop.started"
                                                            : "worker.admin.stop.no-active-match");
                            if (sender instanceof Player player)
                                scheduler.runEntity(player, feedback);
                            else scheduler.runGlobal(feedback);
                        });
    }

    private static Set<UUID> parsePlayers(String value) {
        if (value == null || value.isBlank()) return Set.of();
        Set<UUID> players = new LinkedHashSet<>();
        for (String token : value.split(",")) players.add(UUID.fromString(token));
        return Set.copyOf(players);
    }

    void observe(Player player) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.observe(player);
    }

    synchronized void requestObserve(Player player) {
        WorkerMatchSession session = active;
        if (session == null || !session.isRunningPlayer(player.getUniqueId())) return;
        var observed = session.objectivesFor(player.getUniqueId());
        progressChecks.request(
                player,
                observed,
                () ->
                        isCurrentRunningSession(session, player.getUniqueId())
                                && session.objectivesFor(player.getUniqueId()) == observed,
                () -> session.observe(player, observed));
    }

    private synchronized boolean isCurrentRunningSession(WorkerMatchSession session, UUID player) {
        return active == session && session.isRunningPlayer(player);
    }

    void observeAdvancement(Player player, org.bukkit.advancement.Advancement advancement) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.observeAdvancement(player, advancement);
    }

    void observeEventSignal(Player player, String trigger, String param) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null)
            session.observeEventSignal(player, trigger, param == null ? "" : param);
    }

    void recordEventDistinct(Player player, String bucket, String value) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.recordEventDistinct(player, bucket, value);
    }

    void recordEventCount(Player player, String bucket) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.recordEventCount(player, bucket);
    }

    void recordRidingMovement(
            Player player,
            org.bukkit.Statistic statistic,
            double centimeters,
            BingoRidingTravel.Source source) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.recordRidingMovement(player, statistic, centimeters, source);
    }

    Location respawnLocation(org.bukkit.event.player.PlayerRespawnEvent event) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        return session == null ? null : session.recovery().respawnLocation(event);
    }

    void recoverRespawn(Player player, boolean death) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null)
            session.recovery().recover(player, death, () -> activeSession() == session);
    }

    boolean clearsInventoryOnDeath(Player player) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        return session != null && session.clearsInventoryOnDeath(player.getUniqueId());
    }

    void cancelPendingRespawns() {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.recovery().close();
    }

    boolean isPlaying(UUID playerId) {
        var session = active;
        return session != null && session.isPlaying(playerId);
    }

    boolean isRunningPlayer(UUID playerId) {
        var session = active;
        return session != null && !isNativeSpectator(playerId) && session.isRunningPlayer(playerId);
    }

    synchronized String resolveChampionshipPlaceholder(UUID playerId, String params) {
        return active == null ? null : active.resolveChampionshipPlaceholder(playerId, params);
    }

    synchronized PlayerPresentation playerPresentation(UUID playerId) {
        return active == null
                ? new PlayerPresentation(
                        latestPresentation == null
                                ? ""
                                : latestPresentation.message("papi.spectator"),
                        null,
                        false,
                        latestDaily,
                        latestPresentation == null
                                ? ink.ziip.championshipscore.shared.presentation.PlayerTextFormat
                                        .legacy()
                                : ink.ziip.championshipscore.shared.presentation.PlayerTextFormat
                                        .from(latestPresentation.messages()))
                : active.playerPresentation(playerId);
    }

    boolean nativeTeamMutationSupported() {
        return nativeTeams.mutationSupported();
    }

    void sendTeamMessage(Player sender, Component message) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session == null || !session.sendTeamMessage(sender, message)) {
            sendConfiguredMessage(sender, "chat.team.unavailable");
        }
    }

    boolean sendConfiguredMessage(CommandSender recipient, String key) {
        BingoPresentation presentation;
        synchronized (this) {
            presentation = latestPresentation;
        }
        if (presentation == null) return false;
        recipient.sendMessage(WorkerPresentationService.message(presentation, key));
        return true;
    }

    private static Set<NamespacedKey> loadRecipeKeys(Plugin plugin) {
        Set<NamespacedKey> keys = new LinkedHashSet<>();
        plugin.getServer()
                .recipeIterator()
                .forEachRemaining(
                        recipe -> {
                            if (recipe instanceof Keyed keyed) keys.add(keyed.getKey());
                        });
        return Set.copyOf(keys);
    }

    synchronized boolean canPickupCard(UUID playerId, int teamId) {
        return active != null && active.canPickupCard(playerId, teamId);
    }

    synchronized boolean canPickupSpectatorCard(UUID playerId) {
        return active != null && active.canPickupSpectatorCard(playerId);
    }

    boolean isSpectator(UUID playerId) {
        var transfer = handoff;
        var session = active;
        return session != null && session.isManagedSpectator(playerId)
                || transfer != null
                        && transfer.retain(playerId)
                        && transfer.next().isSpectator(playerId);
    }

    private boolean isNativeSpectator(UUID playerId) {
        Player online = plugin.getServer().getPlayer(playerId);
        return online != null && online.getGameMode() == org.bukkit.GameMode.SPECTATOR;
    }

    synchronized boolean canUseBingoUi(UUID playerId) {
        return active != null && active.canUseBingoUi(playerId);
    }

    boolean handleSpectatorControl(Player player, ItemStack item, boolean rightClick) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        return session != null && session.handleSpectatorControl(player, item, rightClick);
    }

    boolean isProtectedParticipant(UUID playerId) {
        var transfer = handoff;
        var session = active;
        return transfer != null && transfer.retain(playerId)
                || session != null
                        && (session.isProtectedParticipant(playerId)
                                || session.owns(playerId) && isNativeSpectator(playerId));
    }

    boolean isEventWaitingPlayer(UUID playerId) {
        var session = active;
        return session != null && session.isEventWaitingPlayer(playerId);
    }

    boolean isFinalCountdownPlayer(UUID playerId) {
        var session = active;
        return session != null && session.isFinalCountdownPlayer(playerId);
    }

    void openCard(Player player, Integer selectedTeamId) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.openCard(player, selectedTeamId);
    }

    Integer boundCardTeam(org.bukkit.inventory.ItemStack item) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        return session == null ? null : session.boundCardTeam(item);
    }

    void openTeammates(Player player) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.openTeammates(player);
    }

    void openSpectatorTargets(Player player) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.openSpectatorTargets(player);
    }

    void cancelTeammateTeleports(UUID player) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.cancelTeammateTeleports(player);
    }

    synchronized boolean sameTeam(UUID first, UUID second) {
        if (active == null) return false;
        MatchManifest manifest = manifests.get(active.matchId());
        if (manifest == null) return false;
        Integer firstTeam =
                manifest.participants().stream()
                        .filter(player -> player.uuid().equals(first))
                        .map(player -> player.teamId())
                        .findFirst()
                        .orElse(null);
        Integer secondTeam =
                manifest.participants().stream()
                        .filter(player -> player.uuid().equals(second))
                        .map(player -> player.teamId())
                        .findFirst()
                        .orElse(null);
        return firstTeam != null && firstTeam.equals(secondTeam);
    }

    CompletionStage<Boolean> shutdown() {
        progressChecks.close();
        var transfer = handoff;
        if (transfer != null) return transfer.cancel();
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) {
            try {
                if (!session.state().terminal() || session.showingResults())
                    return session.abort("worker-shutdown");
            } finally {
                session.departure().close();
            }
        }
        return CompletableFuture.completedFuture(true);
    }

    void closeDeparture() {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.departure().close();
    }
}
