package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.bingo.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlayerProgressChecks;
import ink.ziip.championshipscore.platform.bukkit.text.PlayerPresentation;
import ink.ziip.championshipscore.protocol.BingoPresentation;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;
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

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/** Worker command dispatcher with match/epoch fencing and a single active-world ownership slot. */
final class WorkerMatchRegistry {
    private final Plugin plugin;
    private final MovementAuthority movement;
    private final WorkerConfig config;
    private final DurableEventOutbox events;
    private final WorkerReturnRouter returnRouter;
    private final WorkerWorldResetCoordinator worldReset;
    private final WorkerWorldController worlds;

    private final PlatformScheduler scheduler;
    private final Set<NamespacedKey> recipeKeys;
    private final WorkerCommands commands;
    private final PlayerProgressChecks progressChecks;
    private volatile WorkerMatchSession active;
    private volatile WorkerRoundHandoff handoff;
    private BingoPresentation latestPresentation;
    private boolean latestDaily;
    private final WorkerMatchJournal journal;

    MovementAuthority movementAuthority() {
        return movement;
    }

    WorkerMatchRegistry(
            Plugin plugin,
            MovementAuthority movement,
            WorkerConfig config,
            DurableEventOutbox events,
            PluginMessagePlayerRouter router,
            Supplier<CompletionStage<Boolean>> lobbyReady,
            WorkerWorldController worlds,
            WorkerMatchJournal journal) {
        this.plugin = plugin;
        this.movement = movement;
        this.config = config;
        this.events = events;
        this.worlds = worlds;

        this.scheduler = new PlatformScheduler(plugin);
        this.progressChecks = new PlayerProgressChecks(plugin);
        this.recipeKeys = loadRecipeKeys(plugin);
        this.journal = journal;
        this.commands =
                new WorkerCommands(config, scheduler, this, events, journal, plugin.getLogger());
        this.worldReset =
                config.allowWorldReuseWithoutReset()
                        ? null
                        : new WorkerWorldResetCoordinator(plugin, config);
        this.returnRouter =
                new WorkerReturnRouter(
                        plugin,
                        router,
                        config.returnServer(),
                        lobbyReady,
                        this::disconnectOnReturn);
    }

    private boolean disconnectOnReturn(UUID id) {
        var session = active;
        return session != null && session.disconnectOnReturn(id);
    }

    CompletionStage<DeliveryDisposition> handle(InboundDelivery<MatchInboundMessage> delivery) {
        return commands.handle(delivery);
    }

    synchronized boolean cancelsHandoff(MatchCommand command) {
        if (handoff == null
                || command.type() != ink.ziip.championshipscore.protocol.MatchCommandType.ABORT
                || !handoff.matches(command)) return false;
        handoff.cancel();
        return true;
    }

    synchronized String refusal(MatchManifest manifest, MatchCommand command) {
        if (handoff != null) return "handoff-in-progress";
        if (active == null || active.readyForReplacement()) {
            return command.attributes().containsKey("previousMatchId")
                    ? "previous-round-unavailable"
                    : null;
        }
        return active.canContinueEvent(manifest, command) ? null : "world-slot-occupied";
    }

    synchronized CompletionStage<Boolean> admit(WorkerMatchSession next, MatchCommand command) {
        var refused = refusal(next.manifest(), command);
        if (refused != null) return commands.reject(WorkerMatchJournal.Key.of(command), refused);
        if (active != null && active.awaitingEventSettlement()) {
            var transfer = new WorkerRoundHandoff(active, next);
            handoff = transfer;
            return transfer.start(scheduler, failure -> commit(transfer, failure));
        }
        if (active != null) active.departure().close();
        return activate(next);
    }

    private synchronized CompletionStage<Boolean> commit(
            WorkerRoundHandoff transfer, Throwable failure) {
        if (handoff != transfer || active != transfer.previous())
            return CompletableFuture.completedFuture(false);
        try {
            if (failure == null && !transfer.cancelled()) {
                transfer.previous().spectators().handoffTo(transfer.next().spectators());
                var previous = transfer.previous();
                previous.departure().close();
                var receipt = previous.events().handoff(transfer.next().manifest());
                return activate(transfer.next())
                        .thenCombine(receipt, (started, ignored) -> started);
            }
            transfer.previous().departure().release();
            if (failure != null)
                plugin.getLogger()
                        .log(
                                java.util.logging.Level.SEVERE,
                                "Bingo round cleanup failed, returning roster",
                                failure);
            var next = transfer.next();
            return commands.reject(
                    new WorkerMatchJournal.Key(next.matchId(), next.epoch()),
                    failure == null ? "handoff-cancelled" : "round-cleanup-failed");
        } finally {
            handoff = null;
        }
    }

    WorkerMatchSession createSession(MatchManifest manifest, MatchCommand command) {
        var next =
                new WorkerMatchSession(
                        plugin,
                        movement,
                        config,
                        manifest,
                        events,
                        returnRouter,
                        worlds,
                        worldReset == null ? () -> {} : worldReset::request,
                        journal,
                        this::activeSession);
        next.awaitCoreSettlement("true".equals(command.attributes().get("coreSettlement")));
        return next;
    }

    private CompletionStage<Boolean> activate(WorkerMatchSession next) {
        progressChecks.clear();
        active = next;
        latestPresentation = next.manifest().runtimeRules().presentation();
        latestDaily = next.dailyMode();
        try {
            return next.prepare();
        } catch (RuntimeException failure) {
            plugin.getLogger()
                    .log(java.util.logging.Level.SEVERE, "Bingo preparation failed", failure);
            return next.abort("preparation-exception");
        }
    }

    Map<String, UUID> worldIds() {
        var ids = new java.util.LinkedHashMap<String, UUID>();
        for (String name : java.util.List.of(config.overworld(), config.nether(), config.end())) {
            var world = plugin.getServer().getWorld(name);
            if (world == null) throw new IllegalStateException("Bingo world is missing: " + name);
            ids.put(name, world.getUID());
        }
        return Map.copyOf(ids);
    }

    CompletionStage<Boolean> recover() {
        return scheduler
                .supplyGlobal(this::worldIds)
                .thenCompose(
                        ids -> journal.recover(ids, config.allowWorldReuseWithoutReset(), events))
                .thenCompose(
                        ready ->
                                scheduler.supplyGlobal(
                                        () -> {
                                            if (ready) return true;
                                            if (worldReset == null)
                                                throw new IllegalStateException(
                                                        "An earlier Bingo match requires a real"
                                                                + " world reset");
                                            plugin.getLogger()
                                                    .info(
                                                            "Resuming Bingo world reset before"
                                                                    + " command admission");
                                            worldReset.request();
                                            return false;
                                        }));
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
            session.arrivals()
                    .admit(player, session.participant(player.getUniqueId()), returnRouter);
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
        var current = plugin.getServer().getPlayer(player.getUniqueId());
        if (current == null || current == player) returnRouter.cancel(player.getUniqueId());
        progressChecks.cancel(player);
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
            // Quit and the global handoff must agree on which round holds the original state.
            if (session != null) session.spectators().disconnected(player);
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

    void requestObserve(Player player) {
        var session = active;
        if (session == null) return;
        var progress = session.progress();
        var check = progress.capture(player);
        if (check == null) return;
        progressChecks.request(
                player, check.objectives(), () -> active == session, () -> progress.observe(check));
    }

    void observeAdvancement(Player player, org.bukkit.advancement.Advancement advancement) {
        var session = active;
        if (session != null) session.progress().advancement(player, advancement);
    }

    void observeEventSignal(Player player, String trigger, String param) {
        var session = active;
        if (session != null) {
            var progress = session.progress();
            progress.signal(progress.capture(player), trigger, param);
        }
    }

    void recordEventDistinct(Player player, String bucket, String value) {
        var session = active;
        if (session != null) session.progress().distinct(player, bucket, value);
    }

    void recordEventCount(Player player, String bucket) {
        var session = active;
        if (session != null) session.progress().count(player, bucket);
    }

    void recordRidingMovement(
            Player player,
            org.bukkit.Statistic statistic,
            double centimeters,
            BingoRidingTravel.Source source) {
        var session = active;
        if (session != null) session.progress().riding(player, statistic, centimeters, source);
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
        if (active != null) return active.playerPresentation(playerId);
        var format =
                latestPresentation == null
                        ? ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.legacy()
                        : ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.from(
                                latestPresentation.messages());
        Player online =
                plugin == null || plugin.getServer() == null
                        ? null
                        : plugin.getServer().getPlayer(playerId);
        String label =
                !latestDaily && online != null && online.hasPermission("cc.admin")
                        ? format.adminLabel()
                        : latestPresentation == null
                                ? ""
                                : latestPresentation.message("papi.spectator");
        return new PlayerPresentation(label, null, false, latestDaily, format);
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

    boolean isSpectator(UUID playerId) {
        var transfer = handoff;
        var session = active;
        return session != null && session.isManagedSpectator(playerId)
                || transfer != null
                        && transfer.retain(playerId)
                        && transfer.next().isSpectator(playerId);
    }

    private boolean isNativeSpectator(UUID playerId) {
        Player online =
                plugin == null || plugin.getServer() == null
                        ? null
                        : plugin.getServer().getPlayer(playerId);
        return online != null && online.getGameMode() == org.bukkit.GameMode.SPECTATOR;
    }

    boolean handleSpectatorControl(Player player, ItemStack item, boolean rightClick) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        return session != null
                && session.spectators().handleSpectatorControl(player, item, rightClick);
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

    void cancelTeammateTeleports(UUID player) {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.travel().cancelTeammateTeleports(player);
    }

    synchronized boolean sameTeam(UUID first, UUID second) {
        if (active == null) return false;
        var source = active.participant(first);
        var target = active.participant(second);
        return target != null && active.currentTeammates(source, target);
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

    synchronized void close() {
        commands.close();
        if (worldReset != null) worldReset.close();
        if (handoff != null) handoff.cancel();
        if (active != null) active.departure().close();
        returnRouter.close();
    }

    synchronized boolean ownsState(WorkerMatchSession session, PlayerSnapshot role) {
        // Eligibility ends immediately. A previously applied effect can outlive its seat
        // until the entity task runs, including during a detached release or handoff.
        var seat = session.participant(role.uuid());
        return active == session && (seat == null || seat == role);
    }
}
