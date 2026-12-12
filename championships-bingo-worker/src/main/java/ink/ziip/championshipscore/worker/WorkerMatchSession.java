package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.bingo.BingoPermanentEffectService;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoStarterKitService;
import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.text.PlayerPresentation;
import ink.ziip.championshipscore.protocol.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.BingoManifestHasher;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.TeamSnapshot;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Instrument;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Note;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/** One isolated match coordinator. It never reads Bukkit state while holding its state lock. */
final class WorkerMatchSession {
    private final Plugin plugin;
    private final WorkerConfig config;
    private final MatchManifest manifest;
    private final WorkerEvents events;
    private final WorkerReturnRouter returnRouter;
    private final WorkerWorldController worlds;
    private final WorkerTeamProjection teamProjection;
    private final WorkerDeparture departure;

    WorkerDeparture departure() {
        return departure;
    }

    private final PlatformScheduler scheduler;
    private final WorkerTravel travel;
    private final WorkerSpectators spectators;

    WorkerTravel travel() {
        return travel;
    }

    WorkerSpectators spectators() {
        return spectators;
    }

    private final WorkerPlayerRecovery recovery;
    private final WorkerCards cards;
    private final WorkerTeamScatterService scatter;
    private final MatchStateMachine lifecycle = new MatchStateMachine();
    private final WorkerBoard board;

    private final WorkerSidebar sidebar;
    private final WorkerProgress progress;
    private final WorkerMatchClock clock;

    WorkerMatchClock clock() {
        return clock;
    }

    private final WorkerRoster participants;
    private final Map<Integer, TeamSnapshot> teams;

    private final WorkerArrivals arrivals;

    WorkerArrivals arrivals() {
        return arrivals;
    }

    private final WorkerPreparation preparation;
    private volatile boolean roundPrepared;
    private final AtomicBoolean sidebarRefreshPending = new AtomicBoolean();

    WorkerMatchSession(
            Plugin plugin,
            WorkerConfig config,
            MatchManifest manifest,
            DurableEventOutbox events,
            WorkerReturnRouter returnRouter,
            WorkerWorldController worlds,
            Runnable worldReset,
            WorkerMatchJournal journal,
            java.util.function.Supplier<WorkerMatchSession> active) {
        this.plugin = plugin;
        this.config = config;
        this.manifest = manifest;
        var controls = WorkerManifestValidation.validate(manifest);
        spectators = new WorkerSpectators(this, plugin, controls);
        this.events = new WorkerEvents(manifest, events);
        this.returnRouter = returnRouter;
        this.worlds = worlds;
        teamProjection = new WorkerTeamProjection(plugin, manifest);
        this.departure =
                new WorkerDeparture(
                        this, plugin, config, returnRouter, events, worldReset, journal, active);
        this.scheduler = new PlatformScheduler(plugin);
        clock = new WorkerMatchClock(this, scheduler, manifest, System::nanoTime);
        travel = new WorkerTravel(this, plugin, scheduler);
        this.board = new WorkerBoard(manifest);
        this.cards =
                new WorkerCards(
                        new NamespacedKey(plugin, "bingo_card"),
                        manifest,
                        (team, player) -> new WorkerCardMapRenderer(manifest, team, player, board),
                        Bukkit::createMap);
        this.scatter = new WorkerTeamScatterService(plugin);
        arrivals =
                new WorkerArrivals(
                        this, plugin, scheduler, teamProjection, () -> active.get() == this);
        recovery = new WorkerPlayerRecovery(this, plugin, scheduler, manifest, config, scatter);
        this.preparation =
                new WorkerPreparation(
                        new WorkerPreparationEffects(
                                this, plugin, config, manifest, scheduler, scatter),
                        manifest.runtimeRules().introductionSeconds(),
                        manifest.runtimeRules().preparationSeconds(),
                        manifest.runtimeRules().finalCountdownSeconds());
        this.sidebar = new WorkerSidebar(manifest, warning -> plugin.getLogger().warning(warning));
        this.progress =
                new WorkerProgress(
                        this,
                        board,
                        scheduler,
                        BingoPermanentEffectService.parse(
                                manifest.runtimeRules().permanentEffects(),
                                warning ->
                                        plugin.getLogger().warning("Bingo manifest: " + warning)));
        this.teams = manifest.teamsById();
        participants = new WorkerRoster(manifest.participants());
    }

    private volatile boolean coreSettlement;
    private volatile boolean released;

    void awaitCoreSettlement(boolean enabled) {
        coreSettlement = enabled && manifest.runMode().formalEvent();
    }

    boolean showingResults() {
        return !released && state() == MatchState.FINISHED;
    }

    boolean awaitingEventSettlement() {
        return coreSettlement && showingResults();
    }

    boolean readyForReplacement() {
        return state().terminal() && departure.complete();
    }

    synchronized boolean canContinueEvent(MatchManifest next, MatchCommand command) {
        return awaitingEventSettlement()
                && next.runMode().formalEvent()
                && matchId().toString().equals(command.attributes().get("previousMatchId"))
                && Long.toString(epoch()).equals(command.attributes().get("previousEpoch"))
                && "true".equals(command.attributes().get("coreSettlement"))
                && manifest.participants().stream()
                        .filter(p -> p.role() == ParticipantRole.PLAYER)
                        .map(p -> Map.entry(p.uuid(), p.teamId()))
                        .collect(java.util.stream.Collectors.toSet())
                        .equals(
                                next.participants().stream()
                                        .filter(p -> p.role() == ParticipantRole.PLAYER)
                                        .map(p -> Map.entry(p.uuid(), p.teamId()))
                                        .collect(java.util.stream.Collectors.toSet()));
    }

    void detachRoster() {
        synchronized (this) {
            released = true;
        }
        cleanup(
                travel::close,
                cards::closeViews,
                this::clearVisibility,
                () -> teamProjection.clear(scheduler));
    }

    void clearTeams(PlatformScheduler cleanup) {
        teamProjection.clear(cleanup);
    }

    void clearPlayer(Player player, PlayerSnapshot role, boolean retained) {
        sidebar.hide(player);
        if (role.role() == ParticipantRole.SPECTATOR) {
            spectators.depart(player, role, retained);
            return;
        }
        player.getInventory().clear();
        PlayerStateService.clearEffects(player);
        PlayerStateService.resetVitals(player);
        if (!retained) {
            spectators.clearMode(player);
            player.setGameMode(GameMode.ADVENTURE);
        }
    }

    WorkerPlayerRecovery recovery() {
        return recovery;
    }

    PlayerSnapshot participant(UUID id) {
        return participants.get(id);
    }

    boolean current(PlayerSnapshot snapshot) {
        return !released && participants.current(snapshot);
    }

    Player onlinePlayer(UUID id) {
        return plugin.getServer().getPlayer(id);
    }

    boolean connected(Player player, PlayerSnapshot snapshot) {
        return current(snapshot) && player.isOnline() && onlinePlayer(snapshot.uuid()) == player;
    }

    boolean introducing() {
        return preparation.introducing();
    }

    boolean roundPrepared() {
        return roundPrepared;
    }

    void showSidebar(Player player, PlayerSnapshot snapshot) {
        sidebar.show(player);
        refreshSidebar(player, snapshot);
    }

    UUID matchId() {
        return manifest.matchId();
    }

    MatchManifest manifest() {
        return manifest;
    }

    long epoch() {
        return manifest.epoch();
    }

    MatchState state() {
        return lifecycle.state();
    }

    boolean eventMode() {
        return manifest.runMode().eventLike();
    }

    boolean dailyMode() {
        return manifest.runMode() == MatchRunMode.DAILY;
    }

    boolean testRun() {
        return manifest.runMode().test();
    }

    WorkerParticipantAccess access(UUID id) {
        var player = participants.get(id);
        return new WorkerParticipantAccess(
                player == null ? null : player.role(),
                lifecycle.state(),
                released,
                coreSettlement,
                roundPrepared);
    }

    boolean owns(UUID id) {
        return access(id).owned();
    }

    boolean isPlaying(UUID id) {
        return access(id).playing();
    }

    boolean isRunningPlayer(UUID id) {
        return access(id).runningPlayer();
    }

    boolean isSpectator(UUID id) {
        return access(id).spectator();
    }

    boolean isManagedSpectator(UUID id) {
        WorkerParticipantAccess access = access(id);
        return access.spectator()
                || access.playing()
                        && preparation.introducing()
                        && manifest.runtimeRules().introductionMode()
                                == BingoIntroductionMode.SPECTATOR;
    }

    String resolveChampionshipPlaceholder(UUID playerId, String params) {
        PlayerSnapshot participant = participants.get(playerId);
        TeamSnapshot team =
                participant == null || participant.teamId() == null
                        ? null
                        : teams.get(participant.teamId());
        return WorkerChampionshipPlaceholderValues.resolve(
                participant,
                team,
                manifest.runtimeRules().presentation(),
                params,
                manifest.runMode() == ink.ziip.championshipscore.protocol.MatchRunMode.DAILY);
    }

    PlayerPresentation playerPresentation(UUID playerId) {
        PlayerSnapshot participant = participants.get(playerId);
        TeamSnapshot team =
                participant == null || participant.teamId() == null
                        ? null
                        : teams.get(participant.teamId());
        String spectator = manifest.runtimeRules().presentation().message("papi.spectator");
        String label =
                team == null
                        ? manifest.runMode() == MatchRunMode.DAILY
                                ? ink.ziip.championshipscore.shared.presentation.MessageTemplate
                                        .render(
                                                manifest.runtimeRules()
                                                        .presentation()
                                                        .message("presentation.daily-game"),
                                                Map.of("%game%", gameName()))
                                : spectator
                        : team.colorCode() + team.name();
        boolean activePlayer =
                participant != null && participant.role() == ParticipantRole.PLAYER && team != null;
        return new PlayerPresentation(
                label,
                team == null ? null : team.colorCode(),
                activePlayer,
                manifest.runMode() == MatchRunMode.DAILY,
                ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.from(
                        manifest.runtimeRules().presentation().messages()));
    }

    boolean sendTeamMessage(Player sender, Component message) {
        TeamSnapshot team;
        List<PlayerSnapshot> recipients;
        PlayerPresentation presentation;
        synchronized (this) {
            PlayerSnapshot senderSnapshot = participants.get(sender.getUniqueId());
            if (released
                    || senderSnapshot == null
                    || senderSnapshot.role() != ParticipantRole.PLAYER
                    || senderSnapshot.teamId() == null
                    || lifecycle.state().terminal()) return false;
            team = teams.get(senderSnapshot.teamId());
            if (team == null) return false;
            recipients = participants.members(team.id());
            presentation = playerPresentation(sender.getUniqueId());
        }
        Component line =
                message("chat.team.prefix")
                        .append(presentation.chatLine(sender.getName(), message));
        scheduler.runGlobal(
                () -> {
                    for (PlayerSnapshot recipientSnapshot : recipients) {
                        Player recipient = plugin.getServer().getPlayer(recipientSnapshot.uuid());
                        if (recipient != null)
                            scheduler.runEntity(
                                    recipient,
                                    () -> {
                                        if (!state().terminal()
                                                && connected(recipient, recipientSnapshot))
                                            recipient.sendMessage(line);
                                    });
                    }
                });
        return true;
    }

    WorkerCards cards() {
        return cards;
    }

    WorkerBoard board() {
        return board;
    }

    boolean isProtectedParticipant(UUID id) {
        return access(id).protectedParticipant();
    }

    boolean isEventWaitingPlayer(UUID id) {
        return access(id).waitingPlayer();
    }

    boolean isFinalCountdownPlayer(UUID id) {
        return access(id).countdownPlayer();
    }

    CompletionStage<Boolean> prepare() {
        synchronized (this) {
            if (lifecycle.state() == MatchState.READY || lifecycle.state() == MatchState.ROUTING) {
                return CompletableFuture.completedFuture(true);
            }
            if (lifecycle.state() != MatchState.CREATED)
                return CompletableFuture.completedFuture(true);
            lifecycle.transitionTo(MatchState.PREPARING);
        }
        if (!manifest.configHash().equals(BingoManifestHasher.hash(manifest))) {
            return failPreparation("manifest-config-hash-mismatch");
        }
        var world = worlds.prepare(manifest);
        if (world == null) return failPreparation("required-world-not-loaded");
        cards.createViews(world);
        var retained = arrivals.retainOnlinePlayers();
        CompletionStage<MatchEvent> published;
        synchronized (this) {
            if (released || state() != MatchState.PREPARING) {

                return CompletableFuture.completedFuture(false);
            }
            lifecycle.transitionTo(MatchState.READY);
            published =
                    events.emit(
                            MatchEventType.READY,
                            Map.of(
                                    "workerId",
                                    config.workerId(),
                                    "configHash",
                                    manifest.configHash(),
                                    "retainedPlayers",
                                    retained));
        }
        updateSidebar();
        return published.thenCompose(
                ignored ->
                        scheduler.supplyGlobal(
                                () -> {
                                    if (released || state().terminal()) return true;
                                    arrivals.admitRetained(returnRouter);
                                    return true;
                                }));
    }

    synchronized boolean beginArrival(PlayerSnapshot snapshot) {
        if (!current(snapshot)) return false;
        if (state() == MatchState.READY) lifecycle.transitionTo(MatchState.ROUTING);
        return switch (state()) {
            case ROUTING, COUNTDOWN, RUNNING -> true;
            default -> false;
        };
    }

    CompletionStage<Boolean> startCommit() {
        synchronized (this) {
            if (lifecycle.state() == MatchState.COUNTDOWN
                    || lifecycle.state() == MatchState.RUNNING) {
                return CompletableFuture.completedFuture(true);
            }
            if ((lifecycle.state() != MatchState.READY && lifecycle.state() != MatchState.ROUTING)
                    || !arrivals.ready()) {
                return CompletableFuture.completedFuture(false);
            }
            // Formal and manual matches may have no players connected when Core commits.
            if (lifecycle.state() == MatchState.READY) lifecycle.transitionTo(MatchState.ROUTING);
            lifecycle.transitionTo(MatchState.COUNTDOWN);
        }
        clock.countdown();
        preparation.start(
                manifest.runtimeRules().showIntroduction()
                        && !manifest.runtimeRules().introductionRules().isEmpty());
        return CompletableFuture.completedFuture(true);
    }

    List<PlayerSnapshot> roster() {
        return participants.snapshot();
    }

    void markRoundPrepared() {
        roundPrepared = true;
        updateSidebar();
    }

    boolean currentPreparationPlayer(
            java.util.function.BooleanSupplier current, Player player, PlayerSnapshot snapshot) {
        return current.getAsBoolean() && connected(player, snapshot);
    }

    void heartbeat() {
        events.emit(
                MatchEventType.HEARTBEAT,
                Map.of(
                        "state",
                        state().name(),
                        "online",
                        Integer.toString(onlineParticipantCount())));
    }

    void syncSpectators() {
        if (state().terminal()) return;
        reconcileVisibility();
        forEachOnlineParticipant(
                (player, snapshot) -> {
                    if (snapshot.role() == ParticipantRole.SPECTATOR) {
                        spectators.applySpectatorState(player);
                    }
                });
    }

    void beginRunning() {
        synchronized (this) {
            if (lifecycle.state() != MatchState.COUNTDOWN) return;
        }
        if (!worlds.startMatch(manifest)) {
            abort("worlds-unavailable-before-start");
            return;
        }

        boolean transitioned;
        synchronized (this) {
            transitioned = lifecycle.state() == MatchState.COUNTDOWN;
            if (transitioned) {
                clock.markStarted();
                lifecycle.transitionTo(MatchState.RUNNING);
                events.emit(MatchEventType.STARTED, Map.of());
            }
        }
        if (!transitioned) {
            worlds.endMatch();
            return;
        }
        updateSidebar();
        Component startTitle = message("bingo.game-start-title");
        Component startSubtitle = message("bingo.game-start-subtitle");
        forEachOnlineParticipant(
                (player, snapshot) -> {
                    if (state() != MatchState.RUNNING) return;
                    player.sendActionBar(message("game.start-action-bar", "%game%", gameName()));
                    showTitle(player, startTitle, startSubtitle, 1, 20, 1);
                    player.playNote(
                            player.getLocation(), Instrument.BIT, Note.natural(1, Note.Tone.C));
                });

        clock.start();
    }

    WorkerProgress progress() {
        return progress;
    }

    boolean clearsInventoryOnDeath(UUID playerId) {
        return isRunningPlayer(playerId)
                && manifest.scoring().variant().difficulty().clearsInventoryOnDeath();
    }

    CompletionStage<Boolean> finish(String reason) {
        WorkerOutcome outcome;
        synchronized (this) {
            if (lifecycle.state() == MatchState.FINISHED
                    || lifecycle.state() == MatchState.ABORTED) {
                return CompletableFuture.completedFuture(true);
            }
            if (lifecycle.state() != MatchState.RUNNING)
                return CompletableFuture.completedFuture(false);
            lifecycle.transitionTo(MatchState.SETTLING);
            outcome = board.finish(reason);
        }
        stopRound();

        CompletionStage<MatchEvent> published;
        synchronized (this) {
            // An abort may have taken ownership while cleanup ran outside the session lock.
            if (lifecycle.state() != MatchState.SETTLING || released)
                return CompletableFuture.completedFuture(false);
            lifecycle.transitionTo(MatchState.FINISHED);
            published = events.emit(MatchEventType.FINISHED, outcome.attributes());
        }
        try {
            WorkerResultDisplay.show(this, outcome);
            if (!coreSettlement) scheduler.runGlobalLater(departure::release, 200L);
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.WARNING, "Unable to show Bingo results", failure);
            if (!coreSettlement) departure.release();
        }
        return published.thenApply(ignored -> true);
    }

    CompletionStage<Boolean> abort(String reason) {
        return abort(reason, Set.of());
    }

    CompletionStage<Boolean> abort(String reason, Set<UUID> disconnectPlayers) {
        if (!disconnectPlayers.isEmpty()
                && (!testRun() || !participants.ids().containsAll(disconnectPlayers)))
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("invalid test disconnect roster"));
        boolean terminal;
        synchronized (this) {
            terminal = lifecycle.state().terminal();
            if (!terminal) lifecycle.transitionTo(MatchState.ABORTED);
        }
        if (terminal) {
            departure.release();
            disconnectTestPlayers(disconnectPlayers);
            return CompletableFuture.completedFuture(true);
        }
        stopRound();

        CompletionStage<MatchEvent> published =
                events.emit(MatchEventType.ABORTED, Map.of("reason", reason));
        departure.release();
        disconnectTestPlayers(disconnectPlayers);
        return published.thenApply(ignored -> true);
    }

    /**
     * Revoked Bot leases cannot return through Core; ordinary developers keep the normal router.
     */
    private void disconnectTestPlayers(Set<UUID> ids) {
        for (UUID id : ids) {
            Player player = plugin.getServer().getPlayer(id);
            if (player != null)
                scheduler.runEntity(
                        player,
                        () -> {
                            if (lifecycle.state().terminal())
                                player.kick(Component.text("Test session released."));
                        });
        }
    }

    void playerLeft(Player player) {
        arrivals.disconnected(player);
        UUID playerId = player.getUniqueId();
        teamProjection.disconnected(player);
        Player online = onlinePlayer(playerId);
        if (online != null && online != player) return;
        progress.playerLeft(playerId);
        if (!owns(playerId)) return;
        travel.forget(playerId);
        recovery.left(player);
        sidebar.hide(player);
        scheduler.runGlobal(this::reconcileVisibility);
        events.emit(MatchEventType.PLAYER_LEFT, Map.of("playerId", playerId.toString()));
    }

    void requestVoluntaryLeave(Player player, boolean spectatorOnly) {
        UUID id = player.getUniqueId();
        WorkerParticipantAccess access = access(id);
        if (!spectatorOnly && access.owned() && !dailyMode()) {
            player.sendMessage(
                    message(
                            eventMode()
                                    ? "worker.play.leave.event-denied"
                                    : "worker.play.leave.daily-only"));
            return;
        }
        if (!access.spectator()) {
            if (spectatorOnly || !access.playing()) {
                player.sendMessage(message("worker.play.leave.not-playing"));
                return;
            }
        }
        travel.forget(id);
        player.sendMessage(message("worker.play.leave.started"));
        events.emit(
                MatchEventType.PLAYER_LEFT,
                Map.of(
                        "playerId",
                        id.toString(),
                        "intent",
                        access.spectator() ? "spectator-leave" : "voluntary"));
    }

    CompletionStage<Boolean> removeParticipants(Set<UUID> playerIds) {
        var removed = removeRoles(playerIds, ParticipantRole.PLAYER);
        if (removed.isEmpty()) return CompletableFuture.completedFuture(true);

        removed.forEach(this::retirePlayer);
        boolean empty;
        MatchState current;
        synchronized (this) {
            empty = !participants.hasPlayers();
            current = lifecycle.state();
        }
        if (!empty) {
            reconcileVisibility();
            updateSidebar();
            return CompletableFuture.completedFuture(true);
        }
        return current == MatchState.RUNNING
                ? finish("all-players-left")
                : abort("all-players-left");
    }

    CompletionStage<Boolean> spectatorCommand(MatchCommand command) {
        var attrs = command.attributes();
        var id = UUID.fromString(attrs.get("playerId"));
        long revision = Long.parseLong(attrs.get("revision"));
        double points = Double.parseDouble(attrs.getOrDefault("points", "0"));
        synchronized (this) {
            if (!participants.acceptSpectatorRevision(id, revision))
                return CompletableFuture.completedFuture(true);
        }
        if (command.type() == ink.ziip.championshipscore.protocol.MatchCommandType.ADD_SPECTATOR)
            return addSpectator(
                    id, attrs.getOrDefault("username", "Spectator"), points, command.messageId());
        return removeSpectator(id, command.messageId());
    }

    private CompletionStage<Boolean> addSpectator(
            UUID playerId, String username, double points, UUID commandId) {
        var connection = onlinePlayer(playerId);
        synchronized (this) {
            if (lifecycle.state().terminal()) return CompletableFuture.completedFuture(false);
            var previous = participant(playerId);
            if (released || !participants.addSpectator(playerId, username, points))
                return CompletableFuture.completedFuture(false);
            var next = participant(playerId);
            if (connection != null && next != previous)
                spectators.rebind(connection, previous, next);
        }
        returnRouter.cancel(playerId);
        updateSidebar();
        reconcileVisibility();
        return events.emit(
                        MatchEventType.SPECTATOR_ADDED,
                        spectatorCommandAttributes(playerId, commandId))
                .thenApply(ignored -> true);
    }

    synchronized boolean currentTeammates(PlayerSnapshot source, PlayerSnapshot target) {
        return !released
                && lifecycle.state() == MatchState.RUNNING
                && plugin.isEnabled()
                && participants.teammates(source, target);
    }

    synchronized boolean currentSpectator(PlayerSnapshot expected) {
        return plugin.isEnabled()
                && participants.current(expected)
                && expected.role() == ParticipantRole.SPECTATOR
                && owns(expected.uuid());
    }

    void prepareParticipantForRound(
            Player player, PlayerSnapshot snapshot, boolean preserveInventory) {
        TeamSnapshot team = teams.get(snapshot.teamId());
        if (team == null) return;
        spectators.clearMode(player);
        if (!preserveInventory) {
            player.getInventory().clear();
            PlayerStateService.clearEffects(player);
            PlayerStateService.resetExperience(player);
        }
        player.setGameMode(GameMode.SURVIVAL);
        player.setInvulnerable(false);
        player.setAllowFlight(false);
        player.setFlying(false);
        PlayerStateService.resetVitals(player);
        if (!BingoStarterKitService.hasKit(player)) {
            WorkerStarterKit.give(
                    player,
                    team,
                    manifest.runtimeRules().presentation(),
                    manifest.scoring().variant().remix(),
                    manifest.runMode() == MatchRunMode.DAILY);
        }
        cards.ensureCard(player, team.id());
        progress.prepare(player);
    }

    synchronized Set<PlayerSnapshot> removeRoles(Set<UUID> ids, ParticipantRole role) {
        if (released) return Set.of();
        return participants.remove(ids, role);
    }

    private void retirePlayer(PlayerSnapshot role) {
        UUID id = role.uuid();
        teamProjection.remove(id);
        progress.playerLeft(id);
        arrivals.forget(id);
        recovery.forget(id);
        travel.forget(id);
        releaseVisibilityForTarget(id);
        departure.removed(role);
    }

    private CompletionStage<Boolean> removeSpectator(UUID playerId, UUID commandId) {
        if (released) return CompletableFuture.completedFuture(true);
        var removed = removeRoles(Set.of(playerId), ParticipantRole.SPECTATOR);
        if (!removed.isEmpty()) {
            removed.forEach(this::retirePlayer);
            updateSidebar();
        }
        return events.emit(
                        MatchEventType.SPECTATOR_REMOVED,
                        spectatorCommandAttributes(playerId, commandId))
                .thenApply(ignored -> true);
    }

    private static Map<String, String> spectatorCommandAttributes(UUID playerId, UUID commandId) {
        return Map.of("playerId", playerId.toString(), "commandId", commandId.toString());
    }

    private CompletionStage<Boolean> failPreparation(String reason) {
        synchronized (this) {
            if (released || state() != MatchState.PREPARING)
                return CompletableFuture.completedFuture(false);
            lifecycle.transitionTo(MatchState.ABORTED);
        }
        stopRound();
        CompletionStage<MatchEvent> published =
                events.emit(MatchEventType.PREPARE_FAILED, Map.of("reason", reason));
        departure.release();
        return published.thenApply(ignored -> true);
    }

    WorkerEvents events() {
        return events;
    }

    private void stopRound() {
        cleanup(
                preparation::close,
                recovery::close,
                travel::clear,
                scatter::cancelPending,
                clock::close,
                worlds::endMatch);
    }

    // A failed renderer or task must not strand the remainder of the roster.
    private void cleanup(Runnable... steps) {
        try {
            ResourceCleanup.run(steps);
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.SEVERE, "Bingo cleanup failed for " + matchId(), failure);
        }
    }

    void reconcileVisibility() {
        if (plugin instanceof BingoWorkerPlugin worker) worker.reconcilePlayerVisibility();
    }

    private void releaseVisibilityForTarget(UUID playerId) {
        if (plugin instanceof BingoWorkerPlugin worker) worker.releasePlayerVisibility(playerId);
    }

    private void clearVisibility() {
        for (UUID id : participants.ids()) releaseVisibilityForTarget(id);
    }

    private void updateSidebar() {
        var currentState = state();
        var result = board.result();
        forEachOnlineParticipant(
                (player, snapshot) -> {
                    if (state() == currentState)
                        sidebar.render(player, snapshot, result, currentState);
                });
    }

    void requestSidebarUpdate() {
        if (released || state().terminal() || !sidebarRefreshPending.compareAndSet(false, true))
            return;
        try {
            scheduler.runGlobalLater(
                    () -> {
                        sidebarRefreshPending.set(false);
                        if (!released && !state().terminal()) updateSidebar();
                    },
                    1L);
        } catch (RuntimeException failure) {
            sidebarRefreshPending.set(false);
            throw failure;
        }
    }

    private void refreshSidebar(Player player, PlayerSnapshot viewer) {
        MatchState currentState = state();
        sidebar.render(player, viewer, board.result(), currentState);
    }

    Component message(String key, String... replacements) {
        return WorkerPresentationService.message(
                manifest.runtimeRules().presentation(), key, replacements);
    }

    String gameName() {
        return manifest.runtimeRules().presentation().message("game.name");
    }

    static void showTitle(
            Player player,
            Component title,
            Component subtitle,
            int fadeInTicks,
            int stayTicks,
            int fadeOutTicks) {
        player.showTitle(
                Title.title(
                        title,
                        subtitle,
                        Title.Times.times(
                                Duration.ofMillis(fadeInTicks * 50L),
                                Duration.ofMillis(stayTicks * 50L),
                                Duration.ofMillis(fadeOutTicks * 50L))));
    }

    WorkerWorldController worlds() {
        return worlds;
    }

    Location introductionLocation() {
        return worlds.introductionLocation(manifest);
    }

    Location spectatorLocation() {
        return worlds.spectatorLocation(manifest);
    }

    private int onlineParticipantCount() {
        int online = 0;
        for (UUID playerId : participants.ids()) {
            if (plugin.getServer().getPlayer(playerId) != null) online++;
        }
        return online;
    }

    /** A retired admission may still remove its own bar. Never touch a replacement connection. */
    void hideBar(BossBar bar) {
        for (UUID id : participants.ids()) {
            Player player = plugin.getServer().getPlayer(id);
            if (player != null)
                scheduler.runEntity(
                        player,
                        () -> {
                            if (plugin.getServer().getPlayer(id) == player) player.hideBossBar(bar);
                        });
        }
    }

    void forEachOnlineParticipant(java.util.function.BiConsumer<Player, PlayerSnapshot> action) {
        List<Map.Entry<Player, PlayerSnapshot>> online = new ArrayList<>();
        for (PlayerSnapshot snapshot : participants.snapshot()) {
            Player player = plugin.getServer().getPlayer(snapshot.uuid());
            if (player != null) online.add(Map.entry(player, snapshot));
        }
        for (Map.Entry<Player, PlayerSnapshot> entry : online) {
            scheduler.runEntity(
                    entry.getKey(),
                    () -> {
                        if (connected(entry.getKey(), entry.getValue()))
                            action.accept(entry.getKey(), entry.getValue());
                    });
        }
    }
}
