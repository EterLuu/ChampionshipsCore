package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoPermanentEffectService;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoStarterKitService;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoWorldRules;
import ink.ziip.championshipscore.platform.bukkit.bingo.FrozenBingoTaskText;
import ink.ziip.championshipscore.platform.bukkit.gui.BingoTaskItems;
import ink.ziip.championshipscore.platform.bukkit.gui.InventoryItems;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamService;
import ink.ziip.championshipscore.platform.bukkit.text.PlayerPresentation;
import ink.ziip.championshipscore.protocol.BingoContentCatalog;
import ink.ziip.championshipscore.protocol.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.BingoLocationSnapshot;
import ink.ziip.championshipscore.protocol.BingoManifestHasher;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchMessages;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.TeamSnapshot;
import ink.ziip.championshipscore.shared.presentation.BingoCardPresentation;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;
import ink.ziip.championshipscore.shared.presentation.PlayerListPresentation;
import ink.ziip.championshipscore.shared.presentation.SpectatorControlsPresentation;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Instrument;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Note;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
    private final DurableEventOutbox events;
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

    private final Map<UUID, PlayerSnapshot> participants =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Integer, TeamSnapshot> teams;

    private final WorkerArrivals arrivals;

    WorkerArrivals arrivals() {
        return arrivals;
    }

    private long eventSeq;
    private final WorkerPreparation preparation;
    private volatile boolean roundPrepared;
    private volatile Integer winnerTeamId;
    private final AtomicBoolean sidebarRefreshPending = new AtomicBoolean();

    WorkerMatchSession(
            Plugin plugin,
            WorkerConfig config,
            MatchManifest manifest,
            DurableEventOutbox events,
            WorkerReturnRouter returnRouter,
            WorkerWorldController worlds,
            NativeTeamService nativeTeams,
            Runnable worldReset,
            WorkerTestReleaseJournal journal,
            java.util.function.Supplier<WorkerMatchSession> active) {
        this.plugin = plugin;
        this.config = config;
        this.manifest = manifest;
        manifest.deck()
                .layouts()
                .flatMap(List::stream)
                .forEach(
                        task -> {
                            BingoContentCatalog.worker().requireSupported(task);
                            FrozenBingoTaskText.from(task.attributes());
                        });
        ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.from(
                manifest.runtimeRules().presentation().messages());
        var controls = SpectatorControlsPresentation.from(manifest.runtimeRules().presentation());
        controls.items().values().forEach(InventoryItems::material);
        var cardMenu = BingoCardPresentation.from(manifest.runtimeRules().presentation());
        cardMenu.layout(manifest.scoring().cardWidth());
        InventoryItems.material(cardMenu.info());
        BingoTaskItems.validate(BingoTaskPresentation.from(manifest.runtimeRules().presentation()));
        if (manifest.runtimeRules().presentation().messages().keySet().stream()
                .anyMatch(
                        key ->
                                key.startsWith(
                                        ink.ziip.championshipscore.shared.presentation
                                                .PlayerListPresentation.SPECTATOR_PREFIX)))
            ink.ziip.championshipscore.shared.presentation.PlayerListPresentation.spectator(
                            manifest.runtimeRules().presentation())
                    .items()
                    .values()
                    .forEach(InventoryItems::material);
        if (manifest.runtimeRules().presentation().messages().keySet().stream()
                .anyMatch(key -> key.startsWith(PlayerListPresentation.TEAMMATE_PREFIX)))
            PlayerListPresentation.teammates(manifest.runtimeRules().presentation())
                    .items()
                    .values()
                    .forEach(InventoryItems::material);
        spectators = new WorkerSpectators(this, plugin, controls);
        this.events = events;
        this.returnRouter = returnRouter;
        this.worlds = worlds;
        teamProjection = new WorkerTeamProjection(plugin, manifest, nativeTeams);
        this.departure =
                new WorkerDeparture(
                        this, plugin, config, returnRouter, events, worldReset, journal, active);
        this.scheduler = new PlatformScheduler(plugin);
        clock = new WorkerMatchClock(this, scheduler, manifest, System::nanoTime);
        travel = new WorkerTravel(this, plugin, scheduler);
        this.cards =
                new WorkerCards(
                        new NamespacedKey(plugin, "bingo_card"),
                        manifest,
                        spectators.cardSlot(),
                        (team, player) -> new WorkerCardMapRenderer(manifest, team, player, this),
                        Bukkit::createMap);
        this.scatter = new WorkerTeamScatterService(plugin);
        arrivals = new WorkerArrivals(this, plugin, scheduler, teamProjection);
        recovery = new WorkerPlayerRecovery(this, plugin, scheduler, manifest, config, scatter);
        this.preparation =
                new WorkerPreparation(
                        new WorkerPreparationEffects(
                                this, plugin, config, manifest, scheduler, scatter),
                        manifest.runtimeRules().introductionSeconds(),
                        manifest.runtimeRules().preparationSeconds(),
                        manifest.runtimeRules().finalCountdownSeconds());
        this.board = new WorkerBoard(manifest);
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
        manifest.participants().forEach(player -> participants.put(player.uuid(), player));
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
        released = true;
        cards.closeViews();
        clearVisibility();
        teamProjection.clear();
    }

    void clearPlayer(Player player, boolean retained) {
        sidebar.hide(player);
        player.getInventory().clear();
        PlayerStateService.clearEffects(player);
        PlayerStateService.resetVitals(player);
        if (!retained) {
            SpectatorStateService.clear(player);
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
        return !released && participants.get(snapshot.uuid()) == snapshot;
    }

    boolean connected(Player player, PlayerSnapshot snapshot) {
        return current(snapshot)
                && player.isOnline()
                && plugin.getServer().getPlayer(snapshot.uuid()) == player;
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
        List<UUID> recipients;
        PlayerPresentation presentation;
        synchronized (this) {
            PlayerSnapshot senderSnapshot = participants.get(sender.getUniqueId());
            if (senderSnapshot == null
                    || senderSnapshot.role() != ParticipantRole.PLAYER
                    || senderSnapshot.teamId() == null
                    || lifecycle.state().terminal()) return false;
            team = teams.get(senderSnapshot.teamId());
            if (team == null) return false;
            recipients =
                    participants.values().stream()
                            .filter(
                                    participant ->
                                            participant.role() == ParticipantRole.PLAYER
                                                    && senderSnapshot
                                                            .teamId()
                                                            .equals(participant.teamId()))
                            .map(PlayerSnapshot::uuid)
                            .toList();
            presentation = playerPresentation(sender.getUniqueId());
        }
        Component line =
                message("chat.team.prefix")
                        .append(presentation.chatLine(sender.getName(), message));
        scheduler.runGlobal(
                () -> {
                    for (UUID recipientId : recipients) {
                        Player recipient = plugin.getServer().getPlayer(recipientId);
                        if (recipient != null)
                            scheduler.runEntity(recipient, () -> recipient.sendMessage(line));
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
                return CompletableFuture.completedFuture(false);
            lifecycle.transitionTo(MatchState.PREPARING);
        }
        String scatterWorld =
                manifest.scoring().variant().remix() == BingoRemix.NETHER
                        ? config.nether()
                        : config.overworld();
        World world = plugin.getServer().getWorld(scatterWorld);
        if (world == null
                || plugin.getServer().getWorld(config.nether()) == null
                || plugin.getServer().getWorld(config.end()) == null) {
            return failPreparation("required-world-not-loaded");
        }
        if (!worlds.freeze()) return failPreparation("unable-to-freeze-worlds");
        if (!manifest.configHash().equals(BingoManifestHasher.hash(manifest))) {
            return failPreparation("manifest-config-hash-mismatch");
        }
        try {
            teamProjection.create();
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.SEVERE, "Unable to create native Bingo teams", failure);
            return failPreparation("native-team-sync-failed");
        }
        cards.createViews(world);
        updateSidebar();
        setPvp(false);
        synchronized (this) {
            lifecycle.transitionTo(MatchState.READY);
        }
        return emit(
                        MatchEventType.READY,
                        Map.of(
                                "workerId", config.workerId(),
                                "configHash", manifest.configHash(),
                                "retainedPlayers",
                                        participants.values().stream()
                                                .filter(
                                                        p ->
                                                                p.role() == ParticipantRole.PLAYER
                                                                        && plugin.getServer()
                                                                                        .getPlayer(
                                                                                                p
                                                                                                        .uuid())
                                                                                != null)
                                                .map(p -> p.uuid().toString())
                                                .collect(java.util.stream.Collectors.joining(","))))
                .thenCompose(
                        ignored ->
                                scheduler.supplyGlobal(
                                        () -> {
                                            if (released || state().terminal()) return false;
                                            for (PlayerSnapshot snapshot : participants.values()) {
                                                Player player =
                                                        plugin.getServer()
                                                                .getPlayer(snapshot.uuid());
                                                if (player != null) {
                                                    returnRouter.cancel(snapshot.uuid());
                                                    arrivals.admit(player, snapshot)
                                                            .whenComplete(
                                                                    (accepted, failure) -> {
                                                                        if (failure != null)
                                                                            plugin.getLogger()
                                                                                    .log(
                                                                                            Level
                                                                                                    .WARNING,
                                                                                            "Unable"
                                                                                                + " to admit"
                                                                                                + " retained"
                                                                                                + " Bingo"
                                                                                                + " participant",
                                                                                            failure);
                                                                    });
                                                }
                                            }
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
                    || !arrivals.ready(manifest.participants())) {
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
        return List.copyOf(participants.values());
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
        emit(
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
        completeBeginRunning();
    }

    private void completeBeginRunning() {
        synchronized (this) {
            if (lifecycle.state() != MatchState.COUNTDOWN) return;
        }
        if (!worlds.startMatch()) {
            abort("worlds-unavailable-before-start");
            return;
        }
        applyVariantWorldRules();
        boolean transitioned;
        synchronized (this) {
            transitioned = lifecycle.state() == MatchState.COUNTDOWN;
            if (transitioned) {
                clock.markStarted();
                lifecycle.transitionTo(MatchState.RUNNING);
            }
        }
        if (!transitioned) {
            worlds.freeze();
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
        emit(MatchEventType.STARTED, Map.of());
        clock.start();
    }

    WorkerProgress progress() {
        return progress;
    }

    // Reserve and enqueue under the same lock as scoring, cancellation and final settlement.
    synchronized void publishCompletion(WorkerBoard.Completion completion, PlayerSnapshot player) {
        if (completion.end() == ink.ziip.championshipscore.bingo.engine.BingoBoard.End.WIN)
            winnerTeamId = player.teamId();
        var observation = completion.decision().observation();
        var event = MatchMessages.taskCompleted(observation, ++eventSeq, Clock.systemUTC());
        events.publishEvent(event)
                .exceptionally(
                        error -> {
                            plugin.getLogger()
                                    .log(
                                            Level.SEVERE,
                                            "Unable to publish Bingo completion "
                                                    + event.messageId(),
                                            error);
                            return null;
                        });
    }

    private void applyVariantWorldRules() {
        for (String name : List.of(config.overworld(), config.nether(), config.end())) {
            World world = plugin.getServer().getWorld(name);
            if (world != null) BingoWorldRules.applyVariant(world, manifest.scoring().variant());
        }
    }

    boolean clearsInventoryOnDeath(UUID playerId) {
        return isRunningPlayer(playerId)
                && manifest.scoring().variant().difficulty().clearsInventoryOnDeath();
    }

    CompletionStage<Boolean> finish(String reason) {
        BingoResult result;
        synchronized (this) {
            if (lifecycle.state() == MatchState.FINISHED
                    || lifecycle.state() == MatchState.ABORTED) {
                return CompletableFuture.completedFuture(true);
            }
            if (lifecycle.state() != MatchState.RUNNING)
                return CompletableFuture.completedFuture(false);
            lifecycle.transitionTo(MatchState.SETTLING);
            result = board.result();
        }
        cancelTasks();
        worlds.freeze();
        setPvp(true);
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put("reason", reason);
        attributes.put("resultHash", result.resultHash());
        attributes.put("lastCompletionSeq", Long.toString(result.finalSeq()));
        attributes.put("teamScores", result.teamScores().toString());
        CompletionStage<MatchEvent> published = emit(MatchEventType.FINISHED, attributes);
        synchronized (this) {
            lifecycle.transitionTo(MatchState.FINISHED);
        }
        Integer winnerId = winnerTeamId == null ? result.winnerTeamId() : winnerTeamId;
        TeamSnapshot winner = winnerId == null ? null : teams.get(winnerId);
        winnerTeamId = winner == null ? null : winner.id();
        renderSidebar(result, MatchState.FINISHED);
        WorkerResultDisplay.show(this, result, winner);
        // Match Core's post-game result display window; otherwise the proxy transfer hides the
        // winner/end title in the same tick it is sent.
        if (coreSettlement) forEachOnlineParticipant(recovery::waiting);
        else scheduler.runGlobalLater(departure::release, 200L);
        return published.thenApply(ignored -> true);
    }

    CompletionStage<Boolean> abort(String reason) {
        return abort(reason, Set.of());
    }

    CompletionStage<Boolean> abort(String reason, Set<UUID> disconnectPlayers) {
        if (!disconnectPlayers.isEmpty()
                && (!testRun() || !participants.keySet().containsAll(disconnectPlayers)))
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
        cancelTasks();
        worlds.freeze();
        setPvp(true);
        CompletionStage<MatchEvent> published =
                emit(MatchEventType.ABORTED, Map.of("reason", reason));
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
        UUID playerId = player.getUniqueId();
        progress.blocks().forget(playerId);
        if (!owns(playerId)) return;
        travel.forget(playerId);
        recovery.left(player);
        sidebar.hide(player);
        scheduler.runGlobal(this::reconcileVisibility);
        emit(MatchEventType.PLAYER_LEFT, Map.of("playerId", playerId.toString()));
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
            travel.cancelTeammateTeleports(id);
        }
        player.sendMessage(message("worker.play.leave.started"));
        emit(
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
        teamProjection.remove(removed);
        removed.forEach(this::retirePlayer);
        boolean empty;
        MatchState current;
        synchronized (this) {
            empty =
                    participants.values().stream()
                            .noneMatch(participant -> participant.role() == ParticipantRole.PLAYER);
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

    CompletionStage<Boolean> addSpectator(
            UUID playerId, String username, double points, UUID commandId) {
        synchronized (this) {
            if (lifecycle.state().terminal()) return CompletableFuture.completedFuture(false);
            PlayerSnapshot existing = participants.get(playerId);
            if (existing != null && existing.role() == ParticipantRole.PLAYER) {
                return CompletableFuture.completedFuture(false);
            }
            participants.put(
                    playerId,
                    new PlayerSnapshot(
                            playerId, username, ParticipantRole.SPECTATOR, null, false, points));
        }
        returnRouter.cancel(playerId);
        updateSidebar();
        reconcileVisibility();
        return emit(MatchEventType.SPECTATOR_ADDED, spectatorCommandAttributes(playerId, commandId))
                .thenApply(ignored -> true);
    }

    synchronized boolean currentTeammates(PlayerSnapshot source, PlayerSnapshot target) {
        return source != null
                && !released
                && lifecycle.state() == MatchState.RUNNING
                && plugin.isEnabled()
                && participants.get(source.uuid()) == source
                && source.role() == ParticipantRole.PLAYER
                && source.teamId() != null
                && (target == null
                        || participants.get(target.uuid()) == target
                                && target.role() == ParticipantRole.PLAYER
                                && source.teamId().equals(target.teamId()));
    }

    synchronized boolean currentSpectator(PlayerSnapshot expected) {
        return plugin.isEnabled()
                && participants.get(expected.uuid()) == expected
                && expected.role() == ParticipantRole.SPECTATOR
                && owns(expected.uuid());
    }

    Integer winnerTeamId() {
        return winnerTeamId;
    }

    boolean isBingoWorldName(String name) {
        if (name == null) return false;
        return name.equals(config.overworld())
                || name.equals(config.nether())
                || name.equals(config.end());
    }

    void prepareParticipantForRound(
            Player player, PlayerSnapshot snapshot, boolean preserveInventory) {
        TeamSnapshot team = teams.get(snapshot.teamId());
        if (team == null) return;
        SpectatorStateService.clear(player);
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
        progress.prepare(player, preserveInventory);
    }

    synchronized Set<UUID> removeRoles(Set<UUID> ids, ParticipantRole role) {
        if (released) return Set.of();
        var removed = new java.util.LinkedHashSet<UUID>();
        for (UUID id : ids) {
            var snapshot = participants.get(id);
            if (snapshot != null && snapshot.role() == role && participants.remove(id, snapshot))
                removed.add(id);
        }
        return removed;
    }

    private void retirePlayer(UUID id) {
        progress.blocks().forget(id);
        arrivals.forget(id);
        recovery.forget(id);
        travel.forget(id);
        releaseVisibilityForTarget(id);
        departure.removed(id);
    }

    CompletionStage<Boolean> removeSpectator(UUID playerId, UUID commandId) {
        if (!removeRoles(Set.of(playerId), ParticipantRole.SPECTATOR).isEmpty()) {
            retirePlayer(playerId);
            updateSidebar();
        }
        return emit(
                        MatchEventType.SPECTATOR_REMOVED,
                        spectatorCommandAttributes(playerId, commandId))
                .thenApply(ignored -> true);
    }

    private static Map<String, String> spectatorCommandAttributes(UUID playerId, UUID commandId) {
        return Map.of("playerId", playerId.toString(), "commandId", commandId.toString());
    }

    private CompletionStage<Boolean> failPreparation(String reason) {
        synchronized (this) {
            lifecycle.transitionTo(MatchState.ABORTED);
        }
        cancelTasks();
        worlds.freeze();
        CompletionStage<MatchEvent> published =
                emit(MatchEventType.PREPARE_FAILED, Map.of("reason", reason));
        departure.release();
        return published.thenApply(ignored -> false);
    }

    CompletionStage<Boolean> rejectPreparation(String reason) {
        synchronized (this) {
            if (lifecycle.state() != MatchState.CREATED)
                return CompletableFuture.completedFuture(false);
            lifecycle.transitionTo(MatchState.PREPARING);
        }
        return failPreparation(reason);
    }

    synchronized MatchEvent reserveEvent(MatchEventType type, Map<String, String> attributes) {
        return MatchMessages.event(
                manifest.matchId(),
                manifest.epoch(),
                ++eventSeq,
                type,
                attributes,
                Clock.systemUTC());
    }

    synchronized CompletionStage<MatchEvent> emit(
            MatchEventType type, Map<String, String> attributes) {
        MatchEvent event = reserveEvent(type, attributes);
        return events.publishEvent(event).thenApply(ignored -> event);
    }

    private void cancelTasks() {
        if (preparation != null) preparation.close();
        recovery.close();
        travel.close();
        scatter.cancelPending();
        clock.close();
    }

    void reconcileVisibility() {
        if (plugin instanceof BingoWorkerPlugin worker) worker.reconcilePlayerVisibility();
    }

    private void releaseVisibilityForTarget(UUID playerId) {
        if (plugin instanceof BingoWorkerPlugin worker) worker.releasePlayerVisibility(playerId);
    }

    private void clearVisibility() {
        for (UUID id : participants.keySet()) releaseVisibilityForTarget(id);
    }

    private void updateSidebar() {
        renderSidebar(board.result(), state());
    }

    private void renderSidebar(BingoResult result, MatchState currentState) {
        forEachOnlineParticipant(
                (player, snapshot) -> {
                    if (state() == currentState)
                        sidebar.render(player, snapshot, result, currentState);
                });
    }

    void requestSidebarUpdate() {
        if (!sidebarRefreshPending.compareAndSet(false, true)) return;
        scheduler.runGlobalLater(
                () -> {
                    sidebarRefreshPending.set(false);
                    updateSidebar();
                },
                1L);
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

    void setPvp(boolean enabled) {
        BingoWorldRules.setPvp(
                java.util.Arrays.asList(
                        plugin.getServer().getWorld(config.overworld()),
                        plugin.getServer().getWorld(config.nether()),
                        plugin.getServer().getWorld(config.end())),
                enabled);
    }

    Location introductionLocation() {
        BingoLocationSnapshot configured = manifest.runtimeRules().introductionSpawn();
        return configured == null ? spectatorLocation() : location(configured);
    }

    Location spectatorLocation() {
        BingoLocationSnapshot configured = manifest.runtimeRules().spectatorSpawn();
        if (configured != null) return location(configured);
        World world = plugin.getServer().getWorld(config.overworld());
        return world == null ? null : world.getSpawnLocation();
    }

    private Location location(BingoLocationSnapshot snapshot) {
        String worldName =
                switch (snapshot.dimension()) {
                    case OVERWORLD -> config.overworld();
                    case NETHER -> config.nether();
                    case THE_END -> config.end();
                };
        World world = plugin.getServer().getWorld(worldName);
        return world == null
                ? null
                : new Location(
                        world,
                        snapshot.x(),
                        snapshot.y(),
                        snapshot.z(),
                        snapshot.yaw(),
                        snapshot.pitch());
    }

    private int onlineParticipantCount() {
        int online = 0;
        for (UUID playerId : participants.keySet()) {
            if (plugin.getServer().getPlayer(playerId) != null) online++;
        }
        return online;
    }

    /** A retired admission may still remove its own bar. Never touch a replacement connection. */
    void hideBar(BossBar bar) {
        for (UUID id : participants.keySet()) {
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
        for (PlayerSnapshot snapshot : participants.values()) {
            Player player = plugin.getServer().getPlayer(snapshot.uuid());
            if (player != null) online.add(Map.entry(player, snapshot));
        }
        for (Map.Entry<Player, PlayerSnapshot> entry : online) {
            scheduler.runEntity(
                    entry.getKey(),
                    () -> {
                        if (!released
                                && participants.get(entry.getValue().uuid()) == entry.getValue()
                                && entry.getKey().isOnline()
                                && plugin.getServer().getPlayer(entry.getValue().uuid())
                                        == entry.getKey())
                            action.accept(entry.getKey(), entry.getValue());
                    });
        }
    }
}
