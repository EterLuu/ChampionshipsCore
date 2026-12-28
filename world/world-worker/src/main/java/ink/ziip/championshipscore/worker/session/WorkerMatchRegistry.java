package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlayerProgressChecks;
import ink.ziip.championshipscore.platform.bukkit.text.ChampionshipTabText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.text.PlayerPresentation;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.protocol.transport.DeliveryDisposition;
import ink.ziip.championshipscore.protocol.transport.InboundDelivery;
import ink.ziip.championshipscore.protocol.transport.MatchInboundMessage;
import ink.ziip.championshipscore.worker.WorldWorkerPlugin;
import ink.ziip.championshipscore.worker.command.WorkerAdminStop;
import ink.ziip.championshipscore.worker.command.WorkerCommands;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.presentation.WorkerPresentationService;
import ink.ziip.championshipscore.worker.presentation.WorkerTheme;
import ink.ziip.championshipscore.worker.routing.WorkerReturnRouter;
import ink.ziip.championshipscore.worker.runtime.bingo.BingoWorkerRuntime;
import ink.ziip.championshipscore.worker.storage.DurableEventOutbox;
import ink.ziip.championshipscore.worker.storage.WorkerMatchJournal;
import ink.ziip.championshipscore.worker.world.WorkerWorldController;

import net.kyori.adventure.text.Component;

import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/** One admission state machine per physical slot with process-wide ownership indexes. */
public final class WorkerMatchRegistry {
    private final Plugin plugin;
    private final MovementAuthority movement;
    private final WorkerConfig config;
    private final DurableEventOutbox events;
    private final WorkerReturnRouter returnRouter;
    private final WorkerMatchIndex index;
    private final WorkerSlotDirectory directory;
    private final WorkerWorldController worlds;

    private final PlatformScheduler scheduler;
    private final Set<NamespacedKey> recipeKeys;
    private final WorkerCommands commands;
    private final PlayerProgressChecks progressChecks;
    private volatile WorkerMatchSession active;
    private volatile WorkerRoundHandoff handoff;
    private WorldMatchPresentation latestPresentation;
    private boolean latestDaily;

    private final WorkerMatchJournal journal;

    public MovementAuthority movementAuthority() {
        return movement;
    }

    public WorkerMatchRegistry(
            WorkerSlotDirectory directory,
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
        this.directory = directory;
        this.index =
                directory.register(
                        ink.ziip.championshipscore.protocol.GameType.fromSlot(config.slotId()),
                        this);
        this.returnRouter =
                new WorkerReturnRouter(
                        plugin,
                        router,
                        config.returnServer(),
                        lobbyReady,
                        this::disconnectOnReturn);
    }

    public boolean idle() {
        var current = active;
        return handoff == null
                && commands.idle()
                && (current == null || current.readyForReplacement());
    }

    public boolean holding(org.bukkit.World world) {
        return world == plugin.getServer().getWorlds().getFirst();
    }

    public WorkerMatchSession session(UUID player) {
        var owner = index == null ? active : index.player(player);
        return owner != null && owner.owns(player) ? owner : null;
    }

    public WorkerMatchSession byMatch(UUID id) {
        return index.match(id);
    }

    public WorkerMatchSession byWorld(UUID id) {
        return index.world(id);
    }

    public WorkerMatchSession bingo(UUID player) {
        var session = session(player);
        return session != null && BingoWorkerRuntime.of(session) != null ? session : null;
    }

    private WorkerMatchRegistry owner(UUID id) {
        var current = index == null ? null : index.player(id);
        return current == null ? this : directory.slot(current.manifest().slotId());
    }

    public boolean reserve(MatchManifest manifest) {
        return index.reserve(manifest, active);
    }

    public void cancel(MatchManifest manifest) {
        if (index != null) index.cancel(manifest);
    }

    public CompletionStage<Boolean> changeSpectator(
            WorkerMatchSession session, MatchCommand command) {
        var id = UUID.fromString(command.attributes().get("playerId"));
        boolean adding =
                command.type()
                        == ink.ziip.championshipscore.protocol.MatchCommandType.ADD_SPECTATOR;
        if (adding && !index.takeSeat(id, session)) return CompletableFuture.completedFuture(false);
        try {
            return session.seats().spectatorCommand(command);
        } finally {
            if (session.participant(id) == null) index.removeSeat(id, session);
        }
    }

    private boolean disconnectOnReturn(UUID id) {
        var session = active;
        return session != null && session.disconnectOnReturn(id)
                || index != null && index.player(id) == null && index.revoked(id);
    }

    public CompletionStage<DeliveryDisposition> handle(
            InboundDelivery<MatchInboundMessage> delivery) {
        return commands.handle(delivery);
    }

    public synchronized boolean cancelsHandoff(MatchCommand command) {
        if (handoff == null
                || command.type() != ink.ziip.championshipscore.protocol.MatchCommandType.ABORT
                || !handoff.matches(command)) return false;
        handoff.cancel();
        return true;
    }

    public synchronized String refusal(MatchManifest manifest, MatchCommand command) {
        if (handoff != null) return "handoff-in-progress";
        if (worlds != null && !worlds.available()) return "world-slot-unavailable";
        if (active == null || active.readyForReplacement()) {
            return command.attributes().containsKey("previousMatchId")
                    ? "previous-round-unavailable"
                    : null;
        }
        return active.round().canContinueEvent(manifest, command) ? null : "world-slot-occupied";
    }

    public synchronized CompletionStage<Boolean> admit(
            WorkerMatchSession next, MatchCommand command) {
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

    public WorkerMatchSession createSession(MatchManifest manifest, MatchCommand command) {
        var next =
                new WorkerMatchSession(
                        plugin,
                        movement,
                        config,
                        manifest,
                        events,
                        returnRouter,
                        worlds,
                        worlds::promote,
                        journal,
                        this::activeSession);
        next.attachIndex(index, recipeKeys);
        next.audience().configureTelemetry(command.attributes());
        next.awaitCoreSettlement("true".equals(command.attributes().get("coreSettlement")));
        return next;
    }

    private CompletionStage<Boolean> activate(WorkerMatchSession next) {
        progressChecks.clear();
        index.activate(active, next, worldIds().values());
        active = next;
        latestPresentation = WorkerTheme.templates(next.presentation());
        latestDaily = next.dailyMode();
        try {
            return next.round().prepare();
        } catch (RuntimeException failure) {
            plugin.getLogger()
                    .log(java.util.logging.Level.SEVERE, "Bingo preparation failed", failure);
            return next.round().abort("preparation-exception");
        }
    }

    public Map<String, UUID> worldIds() {
        return worlds.worldIds();
    }

    public CompletionStage<Boolean> recover() {
        return scheduler
                .supplyGlobal(this::worldIds)
                .thenCompose(ids -> journal.recover(ids, false, events))
                .thenCompose(
                        ready -> {
                            if (ready) return CompletableFuture.completedFuture(true);
                            return scheduler
                                    .supplyGlobal(worlds::promote)
                                    .thenCompose(stage -> stage)
                                    .thenCompose(nothing -> scheduler.supplyGlobal(this::worldIds))
                                    .thenCompose(ids -> journal.recover(ids, false, events));
                        });
    }

    public void onJoin(Player player) {
        var registry = owner(player.getUniqueId());
        if (registry != this) {
            registry.onJoin(player);
            return;
        }
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
            if (handoff != null && handoff.next().owns(player.getUniqueId())) {
                returnRouter.cancel(player.getUniqueId());
                return;
            }
        }
        if (session != null && session.owns(player.getUniqueId())) {
            session.runtime().joined(player);
            session.arrivals()
                    .admit(player, session.participant(player.getUniqueId()), returnRouter);
            return;
        }
        var id = player.getUniqueId();
        java.util.function.BooleanSupplier unclaimed =
                () -> {
                    var owner = session(id);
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
                    player.setInvulnerable(true);
                    player.setCanPickupItems(false);
                    var holding = plugin.getServer().getWorlds().getFirst();
                    if (player.getWorld() != holding)
                        SpectatorProtocolGateway.teleportAsync(
                                plugin, player, holding.getSpawnLocation());
                });
        // A proxy may reconnect a player to their last server. The worker is never a lobby: anyone
        // without live match ownership is immediately returned to Core, including after settlement.
        returnRouter.request(id, unclaimed);
    }

    public void onQuit(Player player) {
        var registry = owner(player.getUniqueId());
        if (registry != this) {
            registry.onQuit(player);
            return;
        }
        var current = plugin.getServer().getPlayer(player.getUniqueId());
        if (current != null && current != player) return;
        returnRouter.cancel(player.getUniqueId());
        progressChecks.cancel(player);
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
            // Quit and the global handoff must agree on which round holds the original state.
            if (session != null) session.spectators().disconnected(player);
        }
        if (session != null) {
            session.runtime().quit(player);
            if (session.owns(player.getUniqueId())) session.seats().playerLeft(player);
        }
    }

    public void requestVoluntaryLeave(Player player, boolean spectatorOnly) {
        WorkerMatchSession session = session(player.getUniqueId());
        if (session == null) sendConfiguredMessage(player, "worker.play.leave.not-playing");
        else session.seats().requestVoluntaryLeave(player, spectatorOnly);
    }

    /** Snapshot of the live match session, or {@code null} when none was ever prepared. */
    public WorkerMatchSession activeSession() {
        return active;
    }

    /** Finishes the live match with a normal settlement, mirroring core's /cc game stop. */
    public void requestAdminStop(CommandSender sender) {
        if (sender instanceof Player player && session(player.getUniqueId()) != null) {
            owner(player.getUniqueId()).stopSlot(sender);
            return;
        }
        var candidates = directory.live();
        if (candidates.size() > 1) {
            sender.sendMessage(Component.text("/cc game stop <bingo|minehunt> --confirm"));
            return;
        }
        (candidates.isEmpty() ? this : candidates.getFirst()).stopSlot(sender);
    }

    public void requestAdminStop(CommandSender sender, String slot) {
        var target = directory.slot(slot);
        if (target != null) target.stopSlot(sender);
        else sender.sendMessage(Component.text("/cc game stop <bingo|minehunt> --confirm"));
    }

    private void stopSlot(CommandSender sender) {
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
                        () -> session.round().finish(reason),
                        () -> session.round().abort(reason))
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

    public void requestObserve(Player player) {
        var session = bingo(player.getUniqueId());
        if (session == null) return;
        var progress = BingoWorkerRuntime.of(session).progress();
        var check = progress.capture(player);
        if (check == null) return;
        progressChecks.request(
                player, check.objectives(), () -> active == session, () -> progress.observe(check));
    }

    public void observeAdvancement(Player player, org.bukkit.advancement.Advancement advancement) {
        var session = bingo(player.getUniqueId());
        if (session != null)
            BingoWorkerRuntime.of(session).progress().advancement(player, advancement);
    }

    public void observeEventSignal(Player player, String trigger, String param) {
        var session = bingo(player.getUniqueId());
        if (session != null) {
            var progress = BingoWorkerRuntime.of(session).progress();
            progress.signal(progress.capture(player), trigger, param);
        }
    }

    public void recordEventDistinct(Player player, String bucket, String value) {
        var session = bingo(player.getUniqueId());
        if (session != null)
            BingoWorkerRuntime.of(session).progress().distinct(player, bucket, value);
    }

    public void recordEventCount(Player player, String bucket) {
        var session = bingo(player.getUniqueId());
        if (session != null) BingoWorkerRuntime.of(session).progress().count(player, bucket);
    }

    public void recordRidingMovement(
            Player player,
            org.bukkit.Statistic statistic,
            double centimeters,
            BingoRidingTravel.Source source) {
        var session = bingo(player.getUniqueId());
        if (session != null)
            BingoWorkerRuntime.of(session)
                    .progress()
                    .riding(player, statistic, centimeters, source);
    }

    public Location respawnLocation(org.bukkit.event.player.PlayerRespawnEvent event) {
        WorkerMatchSession session;
        synchronized (this) {
            session = session(event.getPlayer().getUniqueId());
        }
        return session == null ? null : session.recovery().respawnLocation(event);
    }

    public void recoverRespawn(Player player, boolean death) {
        WorkerMatchSession session;
        synchronized (this) {
            session = session(player.getUniqueId());
        }
        if (session != null)
            session.recovery()
                    .recover(player, death, () -> session(player.getUniqueId()) == session);
    }

    public boolean clearsInventoryOnDeath(Player player) {
        WorkerMatchSession session;
        synchronized (this) {
            session = session(player.getUniqueId());
        }
        return session != null && session.clearsInventoryOnDeath(player.getUniqueId());
    }

    public void cancelPendingRespawns() {
        WorkerMatchSession session;
        synchronized (this) {
            session = active;
        }
        if (session != null) session.recovery().close();
    }

    public boolean isPlaying(UUID playerId) {
        var session = session(playerId);
        return session != null && session.isPlaying(playerId);
    }

    public boolean isRunningPlayer(UUID playerId) {
        var session = session(playerId);
        return session != null && !isNativeSpectator(playerId) && session.isRunningPlayer(playerId);
    }

    public synchronized String resolveChampionshipPlaceholder(UUID playerId, String params) {
        var match = playerId == null ? null : session(playerId);
        if (match == null) return ChampionshipTabText.isTabField(params) ? "" : null;
        return match.audience().resolveChampionshipPlaceholder(playerId, params);
    }

    public synchronized PlayerPresentation playerPresentation(UUID playerId) {
        var match = session(playerId);
        if (match != null) return match.audience().playerPresentation(playerId);
        if (index != null)
            return new PlayerPresentation(
                    "",
                    null,
                    false,
                    false,
                    ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.legacy());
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
                        ? LegacyText.translateColorCodes(format.adminLabel())
                        : latestPresentation == null
                                ? ""
                                : latestPresentation.message("papi.spectator");
        return new PlayerPresentation(label, null, false, latestDaily, format);
    }

    public void sendTeamMessage(Player sender, Component message) {
        WorkerMatchSession session;
        synchronized (this) {
            session = session(sender.getUniqueId());
        }
        if (session == null || !session.audience().sendTeamMessage(sender, message)) {
            sendConfiguredMessage(sender, "chat.team.unavailable");
        }
    }

    public boolean sendConfiguredMessage(CommandSender recipient, String key) {
        WorldMatchPresentation presentation;
        synchronized (this) {
            var match = recipient instanceof Player p ? session(p.getUniqueId()) : null;
            presentation = match == null ? latestPresentation : match.presentation();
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

    public boolean isSpectator(UUID playerId) {
        var transfer = owner(playerId).handoff;
        var session = session(playerId);
        return session != null && session.isManagedSpectator(playerId)
                || transfer != null
                        && transfer.retain(playerId)
                        && transfer.next().isSpectator(playerId);
    }

    private boolean isNativeSpectator(UUID playerId) {
        // A projectile can outlive its owner's visit to this region.
        if (plugin instanceof WorldWorkerPlugin worker && worker.playerPackets() != null)
            return worker.playerPackets().nativeSpectator(playerId);
        Player online =
                plugin == null || plugin.getServer() == null
                        ? null
                        : plugin.getServer().getPlayer(playerId);
        return online != null && SpectatorStateService.isSpectatorMode(online.getGameMode());
    }

    public boolean isProtectedParticipant(UUID playerId) {
        var transfer = owner(playerId).handoff;
        var session = session(playerId);
        return session == null
                || transfer != null && transfer.retain(playerId)
                || session != null
                        && (session.isProtectedParticipant(playerId)
                                || session.owns(playerId) && isNativeSpectator(playerId));
    }

    boolean isEventWaitingPlayer(UUID playerId) {
        var session = session(playerId);
        return session != null && session.isEventWaitingPlayer(playerId);
    }

    boolean isFinalCountdownPlayer(UUID playerId) {
        var session = session(playerId);
        return session != null && session.isFinalCountdownPlayer(playerId);
    }

    public void cancelTeammateTeleports(UUID player) {
        WorkerMatchSession session;
        synchronized (this) {
            session = session(player);
        }
        if (session != null) session.travel().cancelTeammateTeleports(player);
    }

    public synchronized boolean sameTeam(UUID first, UUID second) {
        var active = session(first);
        if (active == null || active != session(second)) return false;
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
                    return session.round().abort("worker-shutdown");
            } finally {
                session.departure().close();
            }
        }
        return CompletableFuture.completedFuture(true);
    }

    public synchronized void close() {
        commands.close();

        if (handoff != null) handoff.cancel();
        if (active != null) active.departure().close();
        returnRouter.close();
    }

    public synchronized boolean ownsState(WorkerMatchSession session, PlayerSnapshot role) {
        // Eligibility ends immediately. A previously applied effect can outlive its seat
        // until the entity task runs, including during a detached release or handoff.
        var seat = session.participant(role.uuid());
        return active == session
                && session.mayReturn(role.uuid())
                && (seat == null || seat == role);
    }
}
