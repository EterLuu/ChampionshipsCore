package ink.ziip.championshipscore.worker;

import static ink.ziip.championshipscore.worker.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.bingo.engine.BingoScoringEngine;
import ink.ziip.championshipscore.bingo.engine.ScoringDecision;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoFireworkSupply;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoPermanentEffectService;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoStarterKitService;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoWorldRules;
import ink.ziip.championshipscore.platform.bukkit.bingo.FrozenBingoTaskText;
import ink.ziip.championshipscore.platform.bukkit.gui.BingoTaskItems;
import ink.ziip.championshipscore.platform.bukkit.gui.InventoryItems;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerRespawnRecovery;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerTargetTeleports;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamOverlay;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamService;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.text.PlayerPresentation;
import ink.ziip.championshipscore.protocol.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.BingoLocationSnapshot;
import ink.ziip.championshipscore.protocol.BingoManifestHasher;
import ink.ziip.championshipscore.protocol.BingoMode;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.CompletionObservation;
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
import ink.ziip.championshipscore.protocol.transport.DeliveryReceipt;
import ink.ziip.championshipscore.shared.presentation.BingoCardPresentation;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;
import ink.ziip.championshipscore.shared.presentation.PlayerListPresentation;
import ink.ziip.championshipscore.shared.presentation.SpectatorControlsPresentation;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Instrument;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Note;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scoreboard.Team;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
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
    private final NativeTeamService nativeTeams;
    private final Runnable worldReset;
    private WorkerTestReleaseJournal testReleaseJournal;
    private WorkerTestRelease testRelease;
    private final PlatformScheduler scheduler;
    private final PlayerTargetTeleports teammateTeleports;
    private final PlayerRespawnRecovery respawnRecovery;
    private final WorkerCards cards;
    private final NamespacedKey spectatorControlKey;
    private final WorkerTeamScatterService scatter;
    private final MatchStateMachine lifecycle = new MatchStateMachine();
    private final BingoScoringEngine scoring;
    private final WorkerObjectives objectives;
    private volatile List<BingoTaskSpec> activeTasks;
    private int variationGeneration;
    private final Map<UUID, WorkerObjectives> differentialObjectives = new HashMap<>();
    private final Map<UUID, List<BingoTaskSpec>> differentialTasks = new HashMap<>();
    private final WorkerSidebar sidebar;
    private final List<PotionEffect> permanentEffects;
    private final BingoFireworkSupply fireworkSupply = new BingoFireworkSupply();
    private final Map<UUID, PlayerSnapshot> participants =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Integer, TeamSnapshot> teams;
    private final Map<Integer, Team> nativeScoreboardTeams = new HashMap<>();
    private final NativeTeamOverlay nativeTeamOverlay;

    /** Native scoreboard teams are presentation-only and are unsupported by some Folia builds. */
    private boolean nativeTeamsAvailable;

    private final Set<UUID> arrived = new HashSet<>();

    /** Last live position for a participant who disconnected during the match. */
    private final Map<UUID, Location> lastQuitLocations = new HashMap<>();

    private final Map<UUID, CompletableFuture<Boolean>> spectatorTeleports =
            new ConcurrentHashMap<>();

    private final Set<UUID> preparedPlayers = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<Integer, List<WorkerTaskCompletion>> completionsByCell = new HashMap<>();
    private final Set<Integer> hiddenCells = ConcurrentHashMap.newKeySet();
    private final Set<Integer> lockedCells = ConcurrentHashMap.newKeySet();
    private final Map<Integer, int[]> parallaxOrders = new HashMap<>();
    private long eventSeq;
    private long completionSeq;
    private long startedAtMillis;
    private final WorkerPreparation preparation;
    private volatile boolean roundPrepared;
    private ScheduledTask endTask;
    private ScheduledTask timerTask;
    private ScheduledTask heartbeatTask;
    private ScheduledTask spectatorSyncTask;
    private ScheduledTask pvpTask;
    private ScheduledTask remixTask;
    private volatile BossBar timerBossBar;
    private volatile boolean pvpEnabled;
    private volatile Integer winnerTeamId;
    private final AtomicBoolean sidebarRefreshPending = new AtomicBoolean();
    private static final float MIN_SPECTATOR_SPEED = 0.05F;
    private static final float MAX_SPECTATOR_SPEED = 1.0F;
    private static final int SPECTATOR_CARD_TEAM = WorkerCards.SPECTATOR_CARD_TEAM;

    WorkerMatchSession(
            Plugin plugin,
            WorkerConfig config,
            MatchManifest manifest,
            DurableEventOutbox events,
            WorkerReturnRouter returnRouter,
            WorkerWorldController worlds,
            NativeTeamService nativeTeams,
            Runnable worldReset) {
        this.plugin = plugin;
        this.config = config;
        this.manifest = manifest;
        manifest.tasks().forEach(task -> FrozenBingoTaskText.from(task.attributes()));
        ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.from(
                manifest.runtimeRules().presentation().messages());
        spectatorControls().items().values().forEach(InventoryItems::material);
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
        this.events = events;
        this.returnRouter = returnRouter;
        this.worlds = worlds;
        this.nativeTeams = nativeTeams;
        this.nativeTeamsAvailable = nativeTeams.mutationSupported();
        this.nativeTeamOverlay = nativeTeams.newOverlay();
        this.worldReset = worldReset;
        this.scheduler = new PlatformScheduler(plugin);
        this.teammateTeleports = new PlayerTargetTeleports(plugin);
        this.respawnRecovery = new PlayerRespawnRecovery(plugin);
        this.cards =
                new WorkerCards(
                        new NamespacedKey(plugin, "bingo_card"),
                        manifest,
                        spectatorControls().cardSlot(),
                        (team, player) -> new WorkerCardMapRenderer(manifest, team, player, this),
                        Bukkit::createMap);
        this.spectatorControlKey = new NamespacedKey(plugin, "spectator_control");
        this.scatter = new WorkerTeamScatterService(plugin);
        this.preparation =
                new WorkerPreparation(
                        new WorkerPreparationEffects(
                                this, plugin, config, manifest, scheduler, scatter),
                        manifest.runtimeRules().introductionSeconds(),
                        manifest.runtimeRules().preparationSeconds(),
                        manifest.runtimeRules().finalCountdownSeconds());
        this.scoring = new BingoScoringEngine(manifest);
        this.objectives = new WorkerObjectives(manifest.tasks());
        this.activeTasks = List.copyOf(manifest.tasks());
        if (manifest.scoring().variant().remix() == BingoRemix.DIFFERENTIAL)
            initDifferentialCards();
        this.sidebar = new WorkerSidebar(manifest, warning -> plugin.getLogger().warning(warning));
        this.permanentEffects =
                BingoPermanentEffectService.parse(
                        manifest.runtimeRules().permanentEffects(),
                        warning -> plugin.getLogger().warning("Bingo manifest: " + warning));
        this.teams = manifest.teamsById();
        manifest.participants().forEach(player -> participants.put(player.uuid(), player));
        if (manifest.scoring().variant().remix() == BingoRemix.BLIND)
            manifest.tasks().forEach(task -> hiddenCells.add(task.cellIndex()));
        if (manifest.scoring().variant().remix() == BingoRemix.PARALLAX) initParallaxOrders();
    }

    private volatile boolean coreSettlement;
    private volatile boolean released;

    void awaitCoreSettlement(boolean enabled) {
        coreSettlement = enabled && manifest.runMode().formalEvent();
    }

    boolean awaitingEventSettlement() {
        return coreSettlement && !released && lifecycle.state() == MatchState.FINISHED;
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

    /** Fence old callbacks and finish entity cleanup before the next session takes ownership. */
    CompletionStage<Void> retireForNextRound() {
        released = true;
        cancelTasks();
        cards.closeViews();
        clearVisibility();
        clearNativeTeams();
        var cleanup = new ArrayList<CompletableFuture<Void>>();
        for (PlayerSnapshot snapshot : participants.values()) {
            Player player = plugin.getServer().getPlayer(snapshot.uuid());
            if (player == null) continue;
            cleanup.add(
                    scheduler.runEntityFuture(
                            player,
                            () -> {
                                if (plugin.getServer().getPlayer(snapshot.uuid()) != player) return;
                                sidebar.hide(player);
                                player.getInventory().clear();
                                // New-round admission restores each role through the shared state
                                // service.
                                PlayerStateService.clearEffects(player);
                                PlayerStateService.resetVitals(player);
                            }));
        }
        return CompletableFuture.allOf(cleanup.toArray(CompletableFuture[]::new))
                .handle(
                        (ignored, failure) -> {
                            if (failure != null)
                                plugin.getLogger()
                                        .log(
                                                Level.WARNING,
                                                "A retiring Bingo connection could not be cleared;"
                                                        + " new admission will reset it",
                                                failure);
                            return null;
                        });
    }

    void releaseCancelledHandoff() {
        released = false;
        routeEveryoneBack();
    }

    private void restoreEventWaitingPlayer(Player player, PlayerSnapshot snapshot) {
        if (!awaitingEventSettlement()
                || !player.isOnline()
                || plugin.getServer().getPlayer(snapshot.uuid()) != player
                || participants.get(snapshot.uuid()) != snapshot) return;
        player.setFireTicks(0);
        player.setFallDistance(0);
        PlayerStateService.resetVitals(player);
        if (snapshot.role() == ParticipantRole.SPECTATOR) applySpectatorState(player);
        else {
            SpectatorStateService.clear(player);
            player.setGameMode(GameMode.ADVENTURE);
        }
    }

    UUID matchId() {
        return manifest.matchId();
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

    synchronized boolean testResourcesReleased() {
        return testRelease != null && testRelease.released();
    }

    void testReleaseJournal(WorkerTestReleaseJournal journal) {
        testReleaseJournal = journal;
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

    synchronized boolean canPickupCard(UUID playerId, int teamId) {
        PlayerSnapshot player = participants.get(playerId);
        return player != null
                && player.role() == ParticipantRole.PLAYER
                && Integer.valueOf(teamId).equals(player.teamId());
    }

    synchronized boolean canPickupSpectatorCard(UUID playerId) {
        PlayerSnapshot player = participants.get(playerId);
        return player != null && player.role() == ParticipantRole.SPECTATOR;
    }

    synchronized boolean canUseBingoUi(UUID playerId) {
        return owns(playerId);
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

    Location respawnLocation(org.bukkit.event.player.PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        return ink.ziip.championshipscore.platform.bukkit.bingo.BingoRespawnLocations
                .eventDestination(
                        event,
                        isPlaying(player.getUniqueId())
                                && player.getGameMode() != GameMode.SPECTATOR
                                && !awaitingEventSettlement(),
                        world -> isBingoWorldName(world.getName()),
                        () -> respawnLocation(player.getUniqueId()));
    }

    Location respawnLocation(UUID playerId) {
        PlayerSnapshot snapshot;
        synchronized (this) {
            snapshot = participants.get(playerId);
            if (snapshot == null || (lifecycle.state().terminal() && !awaitingEventSettlement()))
                return null;
        }
        if (awaitingEventSettlement()) return spectatorLocation();
        if (snapshot.role() == ParticipantRole.SPECTATOR) return spectatorLocation();
        if (!isPlaying(playerId)) return null;
        String respawnWorld =
                manifest.scoring().variant().remix() == BingoRemix.NETHER
                        ? config.nether()
                        : config.overworld();
        World world = plugin.getServer().getWorld(respawnWorld);
        return world == null ? null : world.getSpawnLocation();
    }

    private void restoreAfterRespawn(Player player) {
        PlayerSnapshot snapshot;
        synchronized (this) {
            snapshot = participants.get(player.getUniqueId());
            if (snapshot == null || lifecycle.state().terminal()) return;
        }
        restoreParticipantState(player, snapshot);
    }

    void recoverRespawn(
            Player player, boolean death, java.util.function.BooleanSupplier stillActive) {
        if (awaitingEventSettlement()) {
            PlayerSnapshot waiting = participants.get(player.getUniqueId());
            if (waiting == null) return;
            scheduler.runEntityLater(
                    player,
                    () -> {
                        if (!stillActive.getAsBoolean()
                                || !awaitingEventSettlement()
                                || plugin.getServer().getPlayer(waiting.uuid()) != player) return;
                        if (player.isDead()) player.spigot().respawn();
                        restoreEventWaitingPlayer(player, waiting);
                    },
                    1L);
            return;
        }
        PlayerSnapshot expected;
        synchronized (this) {
            expected = participants.get(player.getUniqueId());
            if (expected == null || lifecycle.state().terminal()) return;
        }
        java.util.function.BooleanSupplier current =
                () -> {
                    if (!stillActive.getAsBoolean()) return false;
                    synchronized (this) {
                        return !lifecycle.state().terminal()
                                && participants.get(player.getUniqueId()) == expected;
                    }
                };
        java.util.function.Supplier<Location> destination =
                () ->
                        expected.role() == ParticipantRole.SPECTATOR
                                ? null
                                : ink.ziip.championshipscore.platform.bukkit.bingo
                                        .BingoRespawnLocations.recoveryDestination(
                                        player,
                                        world -> isBingoWorldName(world.getName()),
                                        () -> respawnLocation(player.getUniqueId()));
        if (death) {
            cancelSpectatorTeleport(player.getUniqueId());
            respawnRecovery
                    .death(player, this, current, destination, () -> restoreAfterRespawn(player))
                    .exceptionally(
                            error -> {
                                plugin.getLogger()
                                        .log(Level.WARNING, "Bingo respawn recovery failed", error);
                                return false;
                            });
        } else
            respawnRecovery
                    .respawn(player, this, current, destination, () -> restoreAfterRespawn(player))
                    .exceptionally(
                            error -> {
                                plugin.getLogger()
                                        .log(Level.WARNING, "Bingo respawn recovery failed", error);
                                return false;
                            });
    }

    void cancelRespawnRecovery() {
        if (respawnRecovery != null) respawnRecovery.close();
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
            createNativeTeams();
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
                                                    playerArrived(player)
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

    CompletionStage<Boolean> playerArrived(Player player) {
        PlayerSnapshot snapshot;
        MatchState currentState;
        boolean returning;
        synchronized (this) {
            snapshot = participants.get(player.getUniqueId());
            if (snapshot != null && awaitingEventSettlement())
                return scheduler
                        .runEntityFuture(player, () -> restoreEventWaitingPlayer(player, snapshot))
                        .thenApply(ignored -> awaitingEventSettlement());
            if (snapshot == null || lifecycle.state().terminal() || released) {
                return CompletableFuture.completedFuture(false);
            }
            if (lifecycle.state() == MatchState.READY) lifecycle.transitionTo(MatchState.ROUTING);
            if (lifecycle.state() != MatchState.ROUTING
                    && lifecycle.state() != MatchState.COUNTDOWN
                    && lifecycle.state() != MatchState.RUNNING) {
                return CompletableFuture.completedFuture(false);
            }
            // Every required player has already arrived before COUNTDOWN/RUNNING. Treat a player
            // reconnecting after the round was prepared as a return even if the async arrival
            // acknowledgement raced the disconnect; otherwise they would be prepared and scattered
            // like a new participant, which resets their live position and objective baseline.
            returning =
                    arrived.contains(player.getUniqueId())
                            || lastQuitLocations.containsKey(player.getUniqueId())
                            || (roundPrepared && snapshot.role() == ParticipantRole.PLAYER);
            currentState = lifecycle.state();
            if (testRun()) {
                plugin.getLogger()
                        .info(
                                "TEST_ADMISSION match="
                                        + manifest.matchId()
                                        + " epoch="
                                        + manifest.epoch()
                                        + " player="
                                        + snapshot.uuid()
                                        + " role="
                                        + snapshot.role()
                                        + " stage=join-admission state="
                                        + currentState
                                        + " returning="
                                        + returning
                                        + " atMs="
                                        + System.currentTimeMillis());
            }
            scheduler.runGlobal(() -> syncNativePlayer(snapshot, player.getName()));
            if (returning) {
                scheduler.runEntity(player, () -> restoreParticipantState(player, snapshot));
                return CompletableFuture.completedFuture(true);
            }
        }

        CompletableFuture<Boolean> result = new CompletableFuture<>();
        scheduler.runEntity(
                player,
                () -> {
                    if (released
                            || participants.get(snapshot.uuid()) != snapshot
                            || plugin.getServer().getPlayer(snapshot.uuid()) != player) {
                        result.complete(false);
                        return;
                    }
                    PlayerStateService.resetVitals(player);
                    sidebar.show(player);
                    refreshSidebar(player, snapshot);
                    if (roundPrepared) {
                        if (snapshot.role() == ParticipantRole.SPECTATOR) {
                            player.getInventory().clear();
                            applySpectatorState(player);
                            teleportAndRecord(player, snapshot, spectatorLocation(), result);
                            return;
                        }
                        prepareParticipantForRound(player, snapshot, false);
                        scatter.teleportAsync(player, snapshot.teamId())
                                .whenComplete(
                                        (ignored, failure) ->
                                                recordArrival(snapshot, result, failure));
                        return;
                    }
                    player.getInventory().clear();
                    if (snapshot.role() == ParticipantRole.SPECTATOR) applySpectatorState(player);
                    else
                        applyWaitingParticipantMode(
                                player,
                                currentState == MatchState.COUNTDOWN && preparation.introducing());
                    Location destination =
                            currentState == MatchState.COUNTDOWN && preparation.introducing()
                                    ? introductionLocation()
                                    : spectatorLocation();
                    teleportAndRecord(player, snapshot, destination, result);
                });
        return result;
    }

    private void teleportAndRecord(
            Player player,
            PlayerSnapshot snapshot,
            Location destination,
            CompletableFuture<Boolean> result) {
        if (destination == null) {
            result.complete(false);
            return;
        }
        (snapshot.role() == ParticipantRole.SPECTATOR
                        ? teleportSpectator(player, destination, null)
                        : player.teleportAsync(destination))
                .whenComplete(
                        (success, error) -> {
                            Throwable failure = error;
                            if (failure == null && !Boolean.TRUE.equals(success)) {
                                failure =
                                        new IllegalStateException(
                                                "Bingo arrival teleport was rejected");
                            }
                            recordArrival(snapshot, result, failure);
                        });
    }

    private void recordArrival(
            PlayerSnapshot snapshot, CompletableFuture<Boolean> result, Throwable error) {
        if (error != null) {
            result.completeExceptionally(error);
            return;
        }
        synchronized (this) {
            arrived.add(snapshot.uuid());
        }
        // A late spectator or reconnect gets a new Player entity. Reconcile both directions after
        // admission so active players cannot briefly see the spectator's body.
        scheduler.runGlobal(this::reconcileVisibility);
        if (testRun()) {
            plugin.getLogger()
                    .info(
                            "TEST_ADMISSION match="
                                    + manifest.matchId()
                                    + " epoch="
                                    + manifest.epoch()
                                    + " player="
                                    + snapshot.uuid()
                                    + " role="
                                    + snapshot.role()
                                    + " stage=player-arrived-publish atMs="
                                    + System.currentTimeMillis());
        }
        emit(
                        MatchEventType.PLAYER_ARRIVED,
                        Map.of(
                                "playerId",
                                snapshot.uuid().toString(),
                                "role",
                                snapshot.role().name()))
                .whenComplete(
                        (ignored, publishError) -> {
                            if (testRun()) {
                                plugin.getLogger()
                                        .info(
                                                "TEST_ADMISSION match="
                                                        + manifest.matchId()
                                                        + " epoch="
                                                        + manifest.epoch()
                                                        + " player="
                                                        + snapshot.uuid()
                                                        + " role="
                                                        + snapshot.role()
                                                        + " stage=player-arrived-"
                                                        + (publishError == null
                                                                ? "published"
                                                                : "publish-failed")
                                                        + " atMs="
                                                        + System.currentTimeMillis());
                            }
                            if (publishError == null) result.complete(true);
                            else result.completeExceptionally(publishError);
                        });
    }

    CompletionStage<Boolean> startCommit() {
        synchronized (this) {
            if (lifecycle.state() == MatchState.COUNTDOWN
                    || lifecycle.state() == MatchState.RUNNING) {
                return CompletableFuture.completedFuture(true);
            }
            if ((lifecycle.state() != MatchState.READY && lifecycle.state() != MatchState.ROUTING)
                    || !allRequiredPlayersArrived()) {
                return CompletableFuture.completedFuture(false);
            }
            // Formal and manual matches may have no players connected when Core commits.
            if (lifecycle.state() == MatchState.READY) lifecycle.transitionTo(MatchState.ROUTING);
            lifecycle.transitionTo(MatchState.COUNTDOWN);
        }
        startHeartbeat();
        preparation.start(
                manifest.runtimeRules().showIntroduction()
                        && !manifest.runtimeRules().introductionRules().isEmpty());
        return CompletableFuture.completedFuture(true);
    }

    private synchronized boolean allRequiredPlayersArrived() {
        return manifest.participants().stream()
                .filter(
                        player ->
                                player.role() == ParticipantRole.PLAYER && player.requiredAtStart())
                .allMatch(player -> arrived.contains(player.uuid()));
    }

    List<PlayerSnapshot> preparationParticipants() {
        return List.copyOf(participants.values());
    }

    void markRoundPrepared() {
        roundPrepared = true;
        updateSidebar();
    }

    void prepareParticipantOnce(Player player, PlayerSnapshot snapshot) {
        if (!preparedPlayers.contains(snapshot.uuid()))
            prepareParticipantForRound(player, snapshot, false);
    }

    boolean currentPreparationPlayer(
            java.util.function.BooleanSupplier current, Player player, PlayerSnapshot snapshot) {
        return current.getAsBoolean()
                && player.isOnline()
                && plugin.getServer().getPlayer(snapshot.uuid()) == player
                && participants.get(snapshot.uuid()) == snapshot;
    }

    private void startHeartbeat() {
        if (heartbeatTask != null) return;
        heartbeatTask =
                scheduler.runGlobalTimer(
                        () ->
                                emit(
                                        MatchEventType.HEARTBEAT,
                                        Map.of(
                                                "state",
                                                state().name(),
                                                "online",
                                                Integer.toString(onlineParticipantCount()))),
                        100L,
                        100L);
        spectatorSyncTask = scheduler.runGlobalTimer(this::syncSpectators, 20L, 20L);
    }

    /**
     * Re-issues the read-only card set after reconnects or inventory reconciliation by another
     * plugin.
     */
    private void syncSpectators() {
        if (state().terminal()) return;
        reconcileVisibility();
        forEachOnlineParticipant(
                (player, snapshot) -> {
                    if (snapshot.role() == ParticipantRole.SPECTATOR) {
                        applySpectatorState(player);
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
                lifecycle.transitionTo(MatchState.RUNNING);
                startedAtMillis = System.currentTimeMillis();
            }
        }
        if (!transitioned) {
            worlds.freeze();
            return;
        }
        updateSidebar();
        Component startTitle = message("bingo.game-start-title");
        Component startSubtitle = message("bingo.game-start-subtitle");
        forEachOnlinePlayer(
                player -> {
                    player.sendActionBar(message("game.start-action-bar", "%game%", gameName()));
                    showTitle(player, startTitle, startSubtitle, 1, 20, 1);
                    player.playNote(
                            player.getLocation(), Instrument.BIT, Note.natural(1, Note.Tone.C));
                });
        emit(MatchEventType.STARTED, Map.of());
        endTask = scheduler.runGlobalLater(() -> finish("timer"), manifest.durationSeconds() * 20L);
        timerTask = scheduler.runGlobalTimer(this::updateRunningTimer, 1L, 20L);
        startHeartbeat();
        long pvpDelay = Math.max(1L, manifest.runtimeRules().pvpGraceSeconds() * 20L);
        pvpTask =
                scheduler.runGlobalLater(
                        () -> {
                            setPvp(true);
                            pvpEnabled = true;
                            forEachOnlinePlayer(
                                    player -> player.sendActionBar(message("bingo.pvp-started")));
                        },
                        pvpDelay);
        startTimedRemix();
    }

    void observe(Player player) {
        if (state() != MatchState.RUNNING || player.getGameMode() == GameMode.SPECTATOR) return;
        PlayerSnapshot participant = participants.get(player.getUniqueId());
        if (participant == null || participant.role() != ParticipantRole.PLAYER) return;
        BingoPermanentEffectService.ensure(player, permanentEffects);
        int teamId = participant.teamId();
        for (int cellIndex :
                objectivesFor(player.getUniqueId())
                        .matching(player, cellIndex -> canAttempt(teamId, cellIndex))) {
            acceptCompletion(participant, cellIndex);
        }
    }

    void observeAdvancement(Player player, org.bukkit.advancement.Advancement advancement) {
        if (state() != MatchState.RUNNING || player.getGameMode() == GameMode.SPECTATOR) return;
        PlayerSnapshot participant = participants.get(player.getUniqueId());
        if (participant == null || participant.role() != ParticipantRole.PLAYER) return;
        for (int cellIndex :
                objectivesFor(player.getUniqueId())
                        .matchingAdvancement(
                                advancement,
                                cellIndex -> canAttempt(participant.teamId(), cellIndex)))
            acceptCompletion(participant, cellIndex);
        objectivesFor(player.getUniqueId()).recordCount(player, "advancement_count");
        observe(player);
    }

    void observeEventSignal(Player player, String trigger, String param) {
        if (state() != MatchState.RUNNING || player.getGameMode() == GameMode.SPECTATOR) return;
        PlayerSnapshot participant = participants.get(player.getUniqueId());
        if (participant == null || participant.role() != ParticipantRole.PLAYER) return;
        int teamId = participant.teamId();
        for (int cellIndex :
                objectivesFor(player.getUniqueId())
                        .matchingEventSignal(
                                player,
                                trigger,
                                param,
                                cellIndex -> canAttempt(teamId, cellIndex))) {
            acceptCompletion(participant, cellIndex);
        }
    }

    void recordEventDistinct(Player player, String bucket, String value) {
        if (!isRunningPlayer(player.getUniqueId())) return;
        objectivesFor(player.getUniqueId()).recordDistinct(player, bucket, value);
        observe(player);
    }

    void recordEventCount(Player player, String bucket) {
        if (!isRunningPlayer(player.getUniqueId())) return;
        objectivesFor(player.getUniqueId()).recordCount(player, bucket);
        observe(player);
    }

    void recordRidingMovement(
            Player player,
            org.bukkit.Statistic statistic,
            double centimeters,
            BingoRidingTravel.Source source) {
        if (!isRunningPlayer(player.getUniqueId())) return;
        objectivesFor(player.getUniqueId())
                .recordRidingMovement(player, statistic, centimeters, source);
        observe(player);
    }

    private void acceptCompletion(PlayerSnapshot player, int cellIndex) {
        CompletionObservation observation;
        ScoringDecision decision;
        MatchEvent event;
        CompletionStage<DeliveryReceipt> publication;
        String finishReason = null;
        synchronized (this) {
            if (!isRunningPlayer(player.uuid()) || participants.get(player.uuid()) != player)
                return;
            if (!canAttempt(player.teamId(), cellIndex)) return;
            observation =
                    new CompletionObservation(
                            manifest.matchId(),
                            manifest.epoch(),
                            ++completionSeq,
                            player.teamId(),
                            player.uuid(),
                            cellIndex,
                            elapsedTicks());
            decision = scoring.apply(observation);
            if (!decision.accepted()) {
                throw new IllegalStateException(
                        "Locally validated Bingo completion was rejected: "
                                + decision.rejectionReason());
            }
            recordTaskCompletion(player, observation);
            hiddenCells.remove(cellIndex);
            settleParallax(player.teamId(), cellIndex);
            // Enqueue under the same lock that assigns the sequence. Two region threads may
            // complete cells concurrently, and replay on Core requires contiguous sequences.
            event = MatchMessages.taskCompleted(observation, ++eventSeq, Clock.systemUTC());
            publication = events.publishEvent(event);
            if (winnerTeamId == null) {
                if (scoring.hasWon(player.teamId())) {
                    winnerTeamId = player.teamId();
                    finishReason = "win-condition";
                } else {
                    BingoMode mode = manifest.scoring().variant().mode();
                    if (decision.claimRank() == 0
                            && (mode == BingoMode.POINTS || mode == BingoMode.DOMINATION)
                            && scoring.boardFullyClaimed()) finishReason = "board-claimed";
                }
            }
        }
        publication.exceptionally(
                error -> {
                    plugin.getLogger()
                            .log(
                                    Level.SEVERE,
                                    "Unable to publish Bingo completion " + event.messageId(),
                                    error);
                    return null;
                });
        Component completion =
                message(
                        "bingo.task-completed",
                        "%points%",
                        Integer.toString(decision.cellPoints() + decision.linePointsPerMember()));
        TeamSnapshot team = teams.get(player.teamId());
        Component playerName = Component.text(player.username(), teamColor(team));
        Component taskName = WorkerMenuService.displayName(taskAt(cellIndex, player.uuid()));
        completion =
                completion
                        .replaceText(
                                builder -> builder.matchLiteral("%player%").replacement(playerName))
                        .replaceText(
                                builder -> builder.matchLiteral("%task%").replacement(taskName));
        Component finalCompletion = completion;
        forEachOnlineParticipant(
                (audience, participant) -> {
                    audience.sendMessage(finalCompletion);
                    if (participant.role() == ParticipantRole.PLAYER
                            && player.teamId().equals(participant.teamId())) {
                        audience.sendActionBar(finalCompletion);
                        audience.playSound(
                                audience.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1F, 1.5F);
                    }
                });
        requestSidebarUpdate();
        if (finishReason != null) {
            String reason = finishReason;
            scheduler.runGlobal(() -> finish(reason));
        }
    }

    /** Called under the session lock only after scoring accepts the observation. */
    private void recordTaskCompletion(PlayerSnapshot player, CompletionObservation observation) {
        var identity =
                BingoTaskItems.playerName(
                        BingoTaskPresentation.from(manifest.runtimeRules().presentation()),
                        player.username(),
                        LegacyText.component(
                                teams.get(player.teamId()).name(),
                                teamColor(teams.get(player.teamId()))));
        var completion =
                new WorkerTaskCompletion(
                        player.teamId(),
                        player.uuid(),
                        identity,
                        observation.observedGameTick() / 20);
        completionsByCell
                .computeIfAbsent(observation.cellIndex(), ignored -> new ArrayList<>())
                .add(completion);
        if (manifest.scoring().variant().remix() == BingoRemix.COOP) {
            for (TeamSnapshot creditedTeam : manifest.teams()) {
                int teamId = creditedTeam.id();
                var completed = completionsByCell.get(observation.cellIndex());
                if (completed.stream().noneMatch(value -> value.teamId() == teamId))
                    completed.add(
                            new WorkerTaskCompletion(
                                    teamId,
                                    completion.playerId(),
                                    completion.playerName(),
                                    completion.seconds()));
            }
        }
    }

    private synchronized boolean canAttempt(int teamId, int cellIndex) {
        return !lockedCells.contains(cellIndex) && scoring.canAttempt(teamId, cellIndex);
    }

    private void applyVariantWorldRules() {
        for (String name : List.of(config.overworld(), config.nether(), config.end())) {
            World world = plugin.getServer().getWorld(name);
            if (world != null) BingoWorldRules.applyVariant(world, manifest.scoring().variant());
        }
    }

    private void startTimedRemix() {
        switch (manifest.scoring().variant().remix()) {
            case BLIND ->
                    remixTask = scheduler.runGlobalLater(this::revealBlindCell, 3L * 60L * 20L);
            case FINALE ->
                    remixTask = scheduler.runGlobalLater(this::lockFinaleCell, 5L * 60L * 20L);
            case VARIATION ->
                    remixTask = scheduler.runGlobalLater(this::varyOpenCells, 4L * 60L * 20L);
            default -> {}
        }
    }

    private void revealBlindCell() {
        if (state() != MatchState.RUNNING || hiddenCells.isEmpty()) return;
        List<Integer> candidates = new ArrayList<>(hiddenCells);
        int cell =
                candidates.get(
                        java.util.concurrent.ThreadLocalRandom.current()
                                .nextInt(candidates.size()));
        hiddenCells.remove(cell);
        forEachOnlinePlayer(player -> player.sendMessage(message("remix.blind-revealed")));
        remixTask = scheduler.runGlobalLater(this::revealBlindCell, 60L * 20L);
    }

    private void lockFinaleCell() {
        if (state() != MatchState.RUNNING) return;
        List<Integer> candidates =
                manifest.tasks().stream()
                        .map(BingoTaskSpec::cellIndex)
                        .filter(cell -> !lockedCells.contains(cell))
                        .filter(
                                cell ->
                                        teams.keySet().stream()
                                                .noneMatch(
                                                        team -> scoring.hasCompleted(team, cell)))
                        .toList();
        if (candidates.isEmpty()) {
            scheduler.runGlobal(() -> finish("finale-exhausted"));
            return;
        }
        int cell =
                candidates.get(
                        java.util.concurrent.ThreadLocalRandom.current()
                                .nextInt(candidates.size()));
        lockedCells.add(cell);
        forEachOnlinePlayer(player -> player.sendMessage(message("remix.finale-locked")));
        remixTask = scheduler.runGlobalLater(this::lockFinaleCell, 60L * 20L);
    }

    private void varyOpenCells() {
        if (state() != MatchState.RUNNING) return;
        List<Integer> open =
                activeTasks.stream()
                        .map(BingoTaskSpec::cellIndex)
                        .filter(
                                cell ->
                                        teams.keySet().stream()
                                                .noneMatch(
                                                        team -> scoring.hasCompleted(team, cell)))
                        .sorted()
                        .toList();
        if (open.size() > 1) {
            Map<Integer, BingoTaskSpec> byCell = new HashMap<>();
            activeTasks.forEach(task -> byCell.put(task.cellIndex(), task));
            Map<Integer, BingoTaskSpec> changed = new HashMap<>(byCell);
            variationGeneration++;
            for (int index = 0; index < open.size(); index++) {
                int targetCell = open.get(index);
                BingoTaskSpec source = byCell.get(open.get((index + 1) % open.size()));
                changed.put(
                        targetCell,
                        new BingoTaskSpec(
                                targetCell,
                                source.taskId() + "#v" + variationGeneration,
                                source.taskType(),
                                source.attributes()));
            }
            activeTasks =
                    changed.values().stream()
                            .sorted(java.util.Comparator.comparingInt(BingoTaskSpec::cellIndex))
                            .toList();
            objectives.replace(activeTasks);
            forEachOnlineParticipant(
                    (player, snapshot) -> {
                        if (snapshot.role() == ParticipantRole.PLAYER)
                            objectives.captureBaselines(player);
                    });
            forEachOnlinePlayer(player -> player.sendMessage(message("remix.variation-refreshed")));
        }
        remixTask = scheduler.runGlobalLater(this::varyOpenCells, 4L * 60L * 20L);
    }

    private void initParallaxOrders() {
        int cells = manifest.tasks().size();
        for (int teamId : teams.keySet()) {
            int[] order = new int[cells];
            for (int index = 0; index < cells; index++) order[index] = index;
            java.util.Random random = new java.util.Random(manifest.cardSeed() + teamId * 7919L);
            for (int index = cells - 1; index > 0; index--) {
                int swap = random.nextInt(index + 1);
                int value = order[index];
                order[index] = order[swap];
                order[swap] = value;
            }
            parallaxOrders.put(teamId, order);
        }
    }

    private void initDifferentialCards() {
        for (PlayerSnapshot participant : manifest.participants()) {
            if (participant.role() != ParticipantRole.PLAYER) continue;
            List<BingoTaskSpec> shuffled = new ArrayList<>(manifest.tasks());
            java.util.Collections.shuffle(
                    shuffled,
                    new java.util.Random(
                            manifest.cardSeed() + participant.uuid().hashCode() * 1_000_003L));
            List<BingoTaskSpec> playerTasks = new ArrayList<>(shuffled.size());
            for (int cell = 0; cell < shuffled.size(); cell++) {
                BingoTaskSpec source = shuffled.get(cell);
                playerTasks.add(
                        new BingoTaskSpec(
                                cell,
                                source.taskId() + "@" + cell,
                                source.taskType(),
                                source.attributes()));
            }
            List<BingoTaskSpec> frozen = List.copyOf(playerTasks);
            differentialTasks.put(participant.uuid(), frozen);
            differentialObjectives.put(participant.uuid(), new WorkerObjectives(frozen));
        }
    }

    private WorkerObjectives objectivesFor(UUID playerId) {
        return differentialObjectives.getOrDefault(playerId, objectives);
    }

    private void settleParallax(int teamId, int trueIndex) {
        int[] order = parallaxOrders.get(teamId);
        if (order == null) return;
        int displayedAt = -1;
        for (int index = 0; index < order.length; index++)
            if (order[index] == trueIndex) {
                displayedAt = index;
                break;
            }
        if (displayedAt < 0 || displayedAt == trueIndex) return;
        int displaced = order[trueIndex];
        order[trueIndex] = trueIndex;
        order[displayedAt] = displaced;
    }

    List<BingoTaskSpec> tasksSnapshot() {
        return activeTasks;
    }

    List<BingoTaskSpec> tasksSnapshot(UUID playerId) {
        return differentialTasks.getOrDefault(playerId, activeTasks);
    }

    boolean cellHidden(int cell) {
        return hiddenCells.contains(cell);
    }

    boolean cellLocked(int cell) {
        return lockedCells.contains(cell);
    }

    Set<Integer> hiddenSnapshot() {
        return Set.copyOf(hiddenCells);
    }

    Set<Integer> lockedSnapshot() {
        return Set.copyOf(lockedCells);
    }

    int[] displayOrder(int teamId) {
        int[] order = parallaxOrders.get(teamId);
        return order == null ? null : order.clone();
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
            result = scoring.result();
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
        TeamSnapshot winner =
                winnerTeamId == null ? resolveWinner(result) : teams.get(winnerTeamId);
        winnerTeamId = winner == null ? null : winner.id();
        updateSidebar();
        Component winnerMessage =
                winner == null
                        ? null
                        : message(
                                        "bingo.game-winner",
                                        "%points%",
                                        Integer.toString(
                                                result.teamScores().getOrDefault(winner.id(), 0)))
                                .replaceText(
                                        builder ->
                                                builder.matchLiteral("%team%")
                                                        .replacement(
                                                                LegacyText.component(
                                                                        winner.name(),
                                                                        teamColor(winner))));
        Component endTitle = message("game.completion-title");
        Component endSubtitle = message("bingo.game-end-subtitle");
        // Spectators are part of the frozen participant roster, so they receive the same
        // authoritative
        // winner/chat/title result as players before the return route starts.
        forEachOnlineParticipant(
                (player, snapshot) -> {
                    if (winnerMessage != null) player.sendMessage(winnerMessage);
                    player.sendActionBar(message("game.end-action-bar", "%game%", gameName()));
                    showTitle(player, endTitle, endSubtitle, 1, 20, 1);
                });
        // Match Core's post-game result display window; otherwise the proxy transfer hides the
        // winner/end title in the same tick it is sent.
        if (coreSettlement) forEachOnlineParticipant(this::restoreEventWaitingPlayer);
        else scheduler.runGlobalLater(this::routeEveryoneBack, 200L);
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
            if (testRun()) releaseTestResources();
            else if (awaitingEventSettlement()) routeEveryoneBack();
            disconnectTestPlayers(disconnectPlayers);
            return CompletableFuture.completedFuture(true);
        }
        cancelTasks();
        worlds.freeze();
        setPvp(true);
        CompletionStage<MatchEvent> published =
                emit(MatchEventType.ABORTED, Map.of("reason", reason));
        routeEveryoneBack();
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
        if (respawnRecovery != null) respawnRecovery.cancel(player);
        UUID playerId = player.getUniqueId();
        if (!owns(playerId)) return;
        cancelSpectatorTeleport(playerId);
        teammateTeleports.cancelPlayer(playerId);
        Location quitLocation = player.getLocation().clone();
        String quitWorldName = player.getWorld() == null ? null : player.getWorld().getName();
        synchronized (this) {
            MatchState current = lifecycle.state();
            if ((current == MatchState.COUNTDOWN || current == MatchState.RUNNING)
                    && isBingoWorldName(quitWorldName)) {
                // Proxy reconnects may load the player's data from another backend. Keep an
                // authoritative worker-side position so returning to this match never scatters
                // them.
                lastQuitLocations.put(playerId, quitLocation);
            }
        }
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
            teammateTeleports.cancelPlayer(id);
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
        if (playerIds.isEmpty()) return CompletableFuture.completedFuture(true);
        playerIds.forEach(teammateTeleports::cancelPlayer);
        removeNativeParticipants(playerIds);
        synchronized (this) {
            for (UUID playerId : playerIds) {
                PlayerSnapshot participant = participants.get(playerId);
                if (participant == null || participant.role() != ParticipantRole.PLAYER) continue;
                participants.remove(playerId);
                arrived.remove(playerId);
                lastQuitLocations.remove(playerId);
                preparedPlayers.remove(playerId);
            }
        }
        playerIds.forEach(this::releaseVisibilityForTarget);
        for (UUID playerId : playerIds) {
            Player player = plugin.getServer().getPlayer(playerId);
            if (player == null) continue;
            clearStateAndReturn(player);
        }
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

    void openCard(Player player, Integer selectedTeamId) {
        PlayerSnapshot snapshot;
        Set<Integer> own = new HashSet<>();
        Map<Integer, List<Integer>> all = new HashMap<>();
        Map<Integer, List<WorkerTaskCompletion>> details = new HashMap<>();
        synchronized (this) {
            snapshot = participants.get(player.getUniqueId());
            if (snapshot == null || !owns(player.getUniqueId())) return;
            boolean aggregate =
                    snapshot.role() == ParticipantRole.SPECTATOR
                            && Integer.valueOf(SPECTATOR_CARD_TEAM).equals(selectedTeamId);
            int viewedTeam =
                    snapshot.role() == ParticipantRole.PLAYER
                            ? snapshot.teamId()
                            : selectedTeamId == null ? firstTeamId() : selectedTeamId;
            if (!aggregate && !teams.containsKey(viewedTeam)) return;
            if (!aggregate && viewedTeam >= 0) {
                for (int cell : scoring.completedIndices(viewedTeam)) own.add(cell);
            }
            completionsByCell.forEach(
                    (cell, values) -> {
                        details.put(cell, List.copyOf(values));
                        all.put(cell, values.stream().map(WorkerTaskCompletion::teamId).toList());
                    });
        }
        boolean aggregate =
                snapshot.role() == ParticipantRole.SPECTATOR
                        && Integer.valueOf(SPECTATOR_CARD_TEAM).equals(selectedTeamId);
        int viewedTeam =
                snapshot.role() == ParticipantRole.PLAYER
                        ? snapshot.teamId()
                        : selectedTeamId == null ? firstTeamId() : selectedTeamId;
        List<BingoTaskSpec> viewedTasks =
                snapshot.role() == ParticipantRole.PLAYER || !aggregate
                        ? tasksSnapshot(snapshot.uuid())
                        : tasksSnapshot();
        WorkerMenuService.openCard(
                player,
                manifest,
                viewedTasks,
                Set.copyOf(own),
                Map.copyOf(all),
                hiddenSnapshot(),
                lockedSnapshot(),
                aggregate ? null : displayOrder(viewedTeam),
                aggregate,
                aggregate ? message("card.spectator_map_name") : cards.cardTitle(viewedTeam),
                Map.copyOf(details),
                aggregate ? null : viewedTeam);
    }

    boolean isSpectatorCard(ItemStack item) {
        return cards.isSpectatorCard(item);
    }

    Integer boundCardTeam(ItemStack item) {
        return cards.boundCardTeam(item);
    }

    void openTeammates(Player player) {
        var source = participants.get(player.getUniqueId());
        if (!canUseTeammateCompass(player, source)) return;
        WorkerMenuService.openTeammates(
                player,
                manifest,
                this,
                () -> canUseTeammateCompass(player, source),
                () -> teammates(source),
                target -> teleportToTeammate(player, source, target));
    }

    private synchronized boolean currentTeammates(PlayerSnapshot source, PlayerSnapshot target) {
        return source != null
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

    private boolean canUseTeammateCompass(Player player, PlayerSnapshot expected) {
        return currentTeammates(expected, null)
                && player.isOnline()
                && Bukkit.getPlayer(expected.uuid()) == player
                && !player.isDead()
                && player.getGameMode() != GameMode.SPECTATOR
                && isBingoWorldName(player.getWorld().getName());
    }

    private List<PlayerSnapshot> teammates(PlayerSnapshot source) {
        return participants.values().stream()
                .filter(target -> !target.uuid().equals(source.uuid()))
                .filter(target -> currentTeammates(source, target))
                .filter(
                        target -> {
                            Player online = Bukkit.getPlayer(target.uuid());
                            return online != null && online.isOnline();
                        })
                .toList();
    }

    void openSpectatorTargets(Player player) {
        PlayerSnapshot snapshot = participants.get(player.getUniqueId());
        if (snapshot == null
                || snapshot.role() != ParticipantRole.SPECTATOR
                || !owns(player.getUniqueId())) return;
        WorkerMenuService.openSpectatorTargets(
                player,
                manifest,
                this,
                () -> currentSpectator(snapshot),
                () -> List.copyOf(participants.values()),
                targetId -> {
                    if (!targetId.equals(player.getUniqueId())
                            && participants.containsKey(targetId)
                            && currentSpectator(snapshot))
                        teleportSpectator(player, null, targetId, snapshot);
                });
    }

    private synchronized boolean currentSpectator(PlayerSnapshot expected) {
        return plugin.isEnabled()
                && participants.get(expected.uuid()) == expected
                && expected.role() == ParticipantRole.SPECTATOR
                && owns(expected.uuid());
    }

    private CompletableFuture<Boolean> teleportSpectator(
            Player player, Location fallback, UUID selectedTarget) {
        return teleportSpectator(
                player, fallback, selectedTarget, participants.get(player.getUniqueId()));
    }

    private CompletableFuture<Boolean> teleportSpectator(
            Player player, Location fallback, UUID selectedTarget, PlayerSnapshot source) {
        UUID viewer = player.getUniqueId();
        if (source == null
                || participants.get(viewer) != source
                || source.role() != ParticipantRole.SPECTATOR
                || !owns(viewer)) return CompletableFuture.completedFuture(false);
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        var previous = spectatorTeleports.put(viewer, result);
        if (previous != null) previous.complete(false);
        List<UUID> candidates = new ArrayList<>();
        if (selectedTarget != null) candidates.add(selectedTarget);
        else if (lifecycle.state() == MatchState.RUNNING) {
            participants.values().stream()
                    .filter(candidate -> candidate.role() == ParticipantRole.PLAYER)
                    .map(PlayerSnapshot::uuid)
                    .forEach(candidates::add);
            Collections.shuffle(candidates);
        }
        captureSpectatorDestination(candidates, 0, fallback, selectedTarget == null)
                .thenCompose(
                        location -> {
                            if (location == null || location.getWorld() == null)
                                return CompletableFuture.<Location>completedFuture(null);
                            return location.getWorld()
                                    .getChunkAtAsync(location)
                                    .thenApply(chunk -> location);
                        })
                .whenComplete(
                        (location, failure) -> {
                            if (failure != null) result.completeExceptionally(failure);
                            else if (location == null || !plugin.isEnabled())
                                result.complete(false);
                            else queueSpectatorTeleport(player, source, location, result);
                        });
        result.whenComplete((success, error) -> spectatorTeleports.remove(viewer, result));
        return result;
    }

    private void queueSpectatorTeleport(
            Player player,
            PlayerSnapshot source,
            Location location,
            CompletableFuture<Boolean> result) {
        try {
            boolean accepted =
                    scheduler.runEntity(
                            player,
                            () -> applySpectatorTeleport(player, source, location, result),
                            () -> result.complete(false));
            if (!accepted) result.complete(false);
        } catch (org.bukkit.plugin.IllegalPluginAccessException stopped) {
            result.complete(false);
        }
    }

    private void applySpectatorTeleport(
            Player player,
            PlayerSnapshot source,
            Location location,
            CompletableFuture<Boolean> result) {
        UUID viewer = source.uuid();
        if (result.isDone()
                || spectatorTeleports.get(viewer) != result
                || participants.get(viewer) != source
                || !owns(viewer)
                || !plugin.isEnabled()
                || Bukkit.getPlayer(viewer) != player
                || !player.isOnline()) {
            result.complete(false);
            return;
        }
        try {
            player.teleportAsync(location)
                    .whenComplete(
                            (success, failure) -> {
                                if (failure != null) result.completeExceptionally(failure);
                                else result.complete(Boolean.TRUE.equals(success));
                            });
        } catch (RuntimeException failure) {
            result.completeExceptionally(failure);
        }
    }

    private CompletableFuture<Location> captureSpectatorDestination(
            List<UUID> candidates, int index, Location fallback, boolean requireGameplay) {
        if (index >= candidates.size()) return CompletableFuture.completedFuture(fallback);
        UUID targetId = candidates.get(index);
        Player target = Bukkit.getPlayer(targetId);
        if (target == null)
            return captureSpectatorDestination(candidates, index + 1, fallback, requireGameplay);
        return scheduler
                .supplyEntity(
                        target,
                        () -> {
                            if (!target.isOnline()
                                    || Bukkit.getPlayer(targetId) != target
                                    || !participants.containsKey(targetId)) return null;
                            if (requireGameplay
                                    && (!isPlaying(targetId)
                                            || target.getGameMode() == GameMode.SPECTATOR
                                            || target.isDead())) return null;
                            return target.getLocation();
                        })
                .thenCompose(
                        location ->
                                location != null
                                        ? CompletableFuture.completedFuture(location)
                                        : captureSpectatorDestination(
                                                candidates, index + 1, fallback, requireGameplay));
    }

    private void cancelSpectatorTeleport(UUID playerId) {
        var pending = spectatorTeleports.remove(playerId);
        if (pending != null) pending.complete(false);
    }

    void cancelTeammateTeleports(UUID player) {
        teammateTeleports.cancelPlayer(player);
    }

    private void teleportToTeammate(Player player, PlayerSnapshot source, UUID targetId) {
        if (!canUseTeammateCompass(player, source)) return;
        teammateTeleports.cancel(player.getUniqueId());
        PlayerSnapshot target = participants.get(targetId);
        if (target == null || targetId.equals(source.uuid()) || !currentTeammates(source, target))
            return;
        if (Bukkit.getPlayer(targetId) == null) {
            player.sendMessage(message("compass.target_offline"));
            return;
        }
        teammateTeleports
                .request(
                        player,
                        targetId,
                        () -> canUseTeammateCompass(player, source),
                        online ->
                                currentTeammates(source, target)
                                        && canUseTeammateCompass(online, target),
                        () -> currentTeammates(source, target),
                        () ->
                                player.sendMessage(
                                        message("compass.teleport_success")
                                                .replaceText(
                                                        builder ->
                                                                builder.matchLiteral("{0}")
                                                                        .replacement(
                                                                                Component.text(
                                                                                        target
                                                                                                .username(),
                                                                                        teamColor(
                                                                                                teams
                                                                                                        .get(
                                                                                                                target
                                                                                                                        .teamId())))))))
                .exceptionally(
                        failure -> {
                            plugin.getLogger()
                                    .log(
                                            Level.WARNING,
                                            "Unable to teleport Bingo teammate",
                                            failure);
                            return false;
                        });
    }

    synchronized Map<Integer, List<Integer>> completionSnapshot() {
        Map<Integer, List<Integer>> snapshot = new HashMap<>();
        completionsByCell.forEach(
                (cell, completed) ->
                        snapshot.put(
                                cell,
                                completed.stream().map(WorkerTaskCompletion::teamId).toList()));
        return Map.copyOf(snapshot);
    }

    Integer winnerTeamId() {
        return winnerTeamId;
    }

    private int firstTeamId() {
        return manifest.teams().isEmpty() ? -1 : manifest.teams().getFirst().id();
    }

    private void restoreParticipantState(Player player, PlayerSnapshot snapshot) {
        if (released
                || participants.get(snapshot.uuid()) != snapshot
                || !player.isOnline()
                || plugin.getServer().getPlayer(snapshot.uuid()) != player) return;
        if (awaitingEventSettlement()) {
            restoreEventWaitingPlayer(player, snapshot);
            return;
        }
        if (state().terminal()) return;
        Location lastQuitLocation;
        synchronized (this) {
            lastQuitLocation = lastQuitLocations.remove(snapshot.uuid());
        }
        sidebar.show(player);
        refreshSidebar(player, snapshot);
        if (timerBossBar != null) player.showBossBar(timerBossBar);
        if (preparation.introducing()) {
            if (snapshot.role() == ParticipantRole.SPECTATOR) applySpectatorState(player);
            else applyIntroductionMode(player);
            restoreQuitLocation(player, lastQuitLocation);
            return;
        }
        if (snapshot.role() == ParticipantRole.SPECTATOR) {
            applySpectatorState(player);
            teleportSpectator(player, spectatorLocation(), null);
            return;
        }
        if (!roundPrepared) {
            applyWaitingParticipantMode(player, false);
            restoreQuitLocation(player, lastQuitLocation);
            return;
        }
        if (preparedPlayers.contains(snapshot.uuid())) {
            prepareParticipantForRound(player, snapshot, true);
            restoreRoundLocation(player, snapshot, lastQuitLocation);
            return;
        }
        if (lastQuitLocation != null) {
            // A disconnect proves this is an existing participant even if the initial preparation
            // task had not yet marked the UUID. Reissue only the missing presentation and statistic
            // baselines. If the opening scatter was interrupted, finish it at this team's spawn.
            prepareParticipantForRound(player, snapshot, true);
            objectivesFor(snapshot.uuid()).captureBaselines(player);
            preparedPlayers.add(snapshot.uuid());
            restoreRoundLocation(player, snapshot, lastQuitLocation);
            return;
        }
        prepareParticipantForRound(player, snapshot, false);
        restoreRoundLocation(player, snapshot, lastQuitLocation);
    }

    private void restoreRoundLocation(
            Player player, PlayerSnapshot snapshot, Location lastQuitLocation) {
        if (scatter.hasPlacedPlayer(snapshot.uuid())) {
            restoreQuitLocation(player, lastQuitLocation);
            return;
        }
        scatter.teleportAsync(player, snapshot.teamId())
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure == null) return;
                            plugin.getLogger()
                                    .log(
                                            Level.WARNING,
                                            "Unable to place returning Bingo player at team spawn",
                                            failure);
                            scheduler.runGlobal(() -> abort("team-scatter-teleport-failed"));
                        });
    }

    private void restoreQuitLocation(Player player, Location location) {
        if (location == null || location.getWorld() == null) return;
        player.teleportAsync(location);
    }

    private boolean isBingoWorldName(String name) {
        if (name == null) return false;
        return name.equals(config.overworld())
                || name.equals(config.nether())
                || name.equals(config.end());
    }

    private void prepareParticipantForRound(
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
        BingoPermanentEffectService.ensure(player, permanentEffects);
        if (!preserveInventory) {
            objectivesFor(snapshot.uuid()).prepareParticipant(player);
            preparedPlayers.add(snapshot.uuid());
        }
    }

    private void applyWaitingParticipantMode(Player player, boolean introduction) {
        SpectatorStateService.clear(player);
        if (introduction) {
            applyIntroductionMode(player);
            return;
        }
        player.setGameMode(GameMode.ADVENTURE);
        player.setInvulnerable(false);
        player.setFlying(false);
        player.setAllowFlight(false);
    }

    void applyIntroductionMode(Player player) {
        SpectatorStateService.clear(player);
        GameMode mode =
                manifest.runtimeRules().introductionMode() == BingoIntroductionMode.SPECTATOR
                        ? GameMode.SPECTATOR
                        : GameMode.ADVENTURE;
        if (mode == GameMode.SPECTATOR) {
            SpectatorStateService.apply(player, true);
        } else {
            player.setGameMode(mode);
            player.setInvulnerable(false);
            player.setFlying(false);
            player.setAllowFlight(false);
        }
    }

    void applySpectatorState(Player player) {
        PlayerSnapshot snapshot = participants.get(player.getUniqueId());
        if (snapshot == null || !currentSpectator(snapshot)) return;
        // Late viewers need their private sidebar before the periodic refresh.
        sidebar.show(player);
        refreshSidebar(player, snapshot);
        SpectatorStateService.apply(player, true);
        applySpectatorControls(player);
        if (roundPrepared) cards.ensureSpectatorCards(player);
    }

    boolean handleSpectatorControl(Player player, ItemStack control, boolean rightClick) {
        PlayerSnapshot snapshot = participants.get(player.getUniqueId());
        if (snapshot == null || snapshot.role() != ParticipantRole.SPECTATOR || control == null)
            return false;
        ItemMeta meta = control.getItemMeta();
        if (meta == null) return false;
        String action =
                meta.getPersistentDataContainer()
                        .get(spectatorControlKey, PersistentDataType.STRING);
        if (action == null) return false;
        if (action.equals("teleport")) {
            if (rightClick) openSpectatorTargets(player);
            return true;
        }
        if (action.equals("speed")) {
            float delta = rightClick ? -.05F : .05F;
            player.setFlySpeed(
                    Math.max(
                            MIN_SPECTATOR_SPEED,
                            Math.min(MAX_SPECTATOR_SPEED, player.getFlySpeed() + delta)));
            applySpectatorControls(player);
            var controls = spectatorControls();
            Component feedback =
                    InventoryItems.text(controls.speedFeedback(), spectatorControlValues(player));
            if (legacySpectatorControls())
                feedback =
                        legacyControlStyle(
                                message(
                                        "spectator.speed.feedback",
                                        "%speed%",
                                        spectatorSpeed(player)),
                                "speed.feedback");
            spectatorFeedback(player, feedback, delta > 0 ? 1.25F : 0.8F);
            return true;
        }
        return false;
    }

    private SpectatorControlsPresentation spectatorControls() {
        return SpectatorControlsPresentation.from(manifest.runtimeRules().presentation());
    }

    private boolean legacySpectatorControls() {
        return !manifest.runtimeRules()
                .presentation()
                .messages()
                .containsKey(SpectatorControlsPresentation.PREFIX + "version");
    }

    private static Component legacyControlStyle(Component text, String style) {
        return text.style(
                text.style()
                        .merge(
                                LegacyText.component(
                                                SpectatorControlsPresentation.legacyStyle(style))
                                        .style(),
                                net.kyori.adventure.text.format.Style.Merge.Strategy.ALWAYS));
    }

    private void applySpectatorControls(Player player) {
        var controls = spectatorControls();
        var values = spectatorControlValues(player);
        for (String action : SpectatorControlsPresentation.CONTROLS) {
            ItemStack item;
            if (legacySpectatorControls()) {
                var template = controls.items().get(action);
                var name =
                        legacyControlStyle(
                                action.equals("speed")
                                        ? message(
                                                "spectator.speed.name",
                                                "%speed%",
                                                spectatorSpeed(player))
                                        : message("spectator.teleport.name"),
                                action + ".title");
                List<Component> lore =
                        action.equals("teleport")
                                ? List.of(
                                        legacyControlStyle(
                                                message("spectator.teleport.hint"),
                                                "teleport.hint"))
                                : List.of(
                                        legacyControlStyle(
                                                message("spectator.speed.faster"), "speed.faster"),
                                        legacyControlStyle(
                                                message("spectator.speed.slower"), "speed.slower"));
                item = spectatorControl(InventoryItems.material(template), action, name, lore);
            } else {
                item = InventoryItems.render(controls.items().get(action), values);
                item.editMeta(
                        meta ->
                                meta.getPersistentDataContainer()
                                        .set(
                                                spectatorControlKey,
                                                PersistentDataType.STRING,
                                                action));
            }
            player.getInventory().setItem(controls.slots().get(action), item);
        }
    }

    private ItemStack spectatorControl(
            Material material, String action, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(
                name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        meta.lore(
                lore.stream()
                        .map(
                                line ->
                                        line.decorationIfAbsent(
                                                TextDecoration.ITALIC, TextDecoration.State.FALSE))
                        .toList());
        meta.getPersistentDataContainer()
                .set(spectatorControlKey, PersistentDataType.STRING, action);
        item.setItemMeta(meta);
        return item;
    }

    private static String spectatorSpeed(Player player) {
        return Math.round(player.getFlySpeed() * 100F) + "%";
    }

    private Map<String, String> spectatorControlValues(Player player) {
        return Map.of(
                "%speed%", spectatorSpeed(player),
                "%prefix%",
                        manifest.runtimeRules()
                                .presentation()
                                .messages()
                                .getOrDefault("prefix", ""));
    }

    private static void spectatorFeedback(Player player, Component message, float pitch) {
        player.sendActionBar(message);
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7F, pitch);
    }

    CompletionStage<Boolean> removeSpectator(
            UUID playerId, UUID commandId, java.util.function.BooleanSupplier currentMatch) {
        cancelSpectatorTeleport(playerId);
        teammateTeleports.cancelPlayer(playerId);
        boolean removed;
        synchronized (this) {
            PlayerSnapshot existing = participants.get(playerId);
            removed = existing != null && existing.role() == ParticipantRole.SPECTATOR;
            if (removed) {
                participants.remove(playerId);
                arrived.remove(playerId);
                lastQuitLocations.remove(playerId);
            }
        }
        if (removed) {
            releaseVisibilityForTarget(playerId);
            updateSidebar();
            Player player = plugin.getServer().getPlayer(playerId);
            if (player != null) {
                clearStateAndReturn(
                        player,
                        () -> currentMatch.getAsBoolean() && !participants.containsKey(playerId));
            }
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
        clearVisibility();
        clearNativeTeams();
        worlds.freeze();
        CompletionStage<MatchEvent> published =
                emit(MatchEventType.PREPARE_FAILED, Map.of("reason", reason));
        if (testRun()) routeEveryoneBack();
        else worldReset.run();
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

    private synchronized CompletionStage<MatchEvent> emit(
            MatchEventType type, Map<String, String> attributes) {
        MatchEvent event =
                MatchMessages.event(
                        manifest.matchId(),
                        manifest.epoch(),
                        ++eventSeq,
                        type,
                        attributes,
                        Clock.systemUTC());
        return events.publishEvent(event).thenApply(ignored -> event);
    }

    private void routeEveryoneBack() {
        if (testRun()) {
            releaseTestResources();
            return;
        }
        synchronized (this) {
            if (released) return;
            released = true;
        }
        clearVisibility();
        clearNativeTeams();
        List<PlayerSnapshot> routingParticipants;
        synchronized (this) {
            routingParticipants = List.copyOf(participants.values());
        }
        for (PlayerSnapshot participant : routingParticipants) {
            Player player = plugin.getServer().getPlayer(participant.uuid());
            if (player != null) {
                clearStateAndReturn(player);
            } else returnRouter.request(participant.uuid());
        }
        worldReset.run();
    }

    private CompletionStage<Void> releaseTestResources() {
        return testRelease().release();
    }

    private synchronized WorkerTestRelease testRelease() {
        if (testRelease == null)
            testRelease =
                    new WorkerTestRelease(
                            new TestReleaseEffects(), config.allowWorldReuseWithoutReset());
        return testRelease;
    }

    void closeTestRelease() {
        if (testRun()) testRelease().close();
    }

    /** Bukkit operations stay on the global/entity scheduler; the release owns their ordering. */
    private final class TestReleaseEffects implements WorkerTestRelease.Effects {
        public boolean terminal() {
            return state().terminal();
        }

        public List<UUID> participants() {
            synchronized (WorkerMatchSession.this) {
                return List.copyOf(participants.keySet());
            }
        }

        public CompletionStage<Void> global(
                java.util.function.Supplier<CompletionStage<Void>> action) {
            return scheduler.supplyGlobal(action::get).thenCompose(stage -> stage);
        }

        public CompletionStage<Void> clear(List<UUID> ids, Runnable checkActive) {
            clearVisibility();
            clearNativeTeams();
            var cleared = new ArrayList<CompletableFuture<Void>>();
            for (UUID id : ids) {
                Player player = plugin.getServer().getPlayer(id);
                if (player == null) continue;
                cleared.add(
                        scheduler
                                .supplyEntity(
                                        player,
                                        () -> {
                                            checkActive.run();
                                            sidebar.hide(player);
                                            player.getInventory().clear();
                                            SpectatorStateService.clear(player);
                                            PlayerStateService.clearEffects(player);
                                            PlayerStateService.resetVitals(player);
                                            player.setGameMode(GameMode.ADVENTURE);
                                            return Boolean.TRUE;
                                        })
                                .thenCompose(
                                        executed ->
                                                scheduler.supplyGlobal(
                                                        () -> {
                                                            checkActive.run();
                                                            if (!Boolean.TRUE.equals(executed)
                                                                    && plugin.getServer()
                                                                                    .getPlayer(id)
                                                                            != null)
                                                                throw new IllegalStateException(
                                                                        "Test entity cleanup"
                                                                                + " retired while"
                                                                                + " connection"
                                                                                + " remains");
                                                            return (Void) null;
                                                        }))
                                .toCompletableFuture());
            }
            return CompletableFuture.allOf(cleared.toArray(CompletableFuture[]::new));
        }

        public CompletionStage<Void> depart(List<UUID> ids) {
            // Batch all proxy requests in one global task, including on 64-player releases.
            var departures =
                    ids.stream()
                            .map(
                                    id ->
                                            returnRouter
                                                    .requestAndAwaitDeparture(id)
                                                    .toCompletableFuture())
                            .toList();
            return CompletableFuture.allOf(departures.toArray(CompletableFuture[]::new));
        }

        public MatchEvent reserveEvent(boolean reuse) {
            synchronized (WorkerMatchSession.this) {
                return MatchMessages.event(
                        manifest.matchId(),
                        manifest.epoch(),
                        ++eventSeq,
                        MatchEventType.RELEASED,
                        Map.of("worlds", reuse ? "reused" : "reset"),
                        Clock.systemUTC());
            }
        }

        public Map<String, UUID> worldIds() {
            var ids = new LinkedHashMap<String, UUID>();
            for (String name : List.of(config.overworld(), config.nether(), config.end())) {
                var world = plugin.getServer().getWorld(name);
                if (world == null)
                    throw new IllegalStateException("release world is unavailable: " + name);
                ids.put(name, world.getUID());
            }
            return ids;
        }

        public void stage(WorkerTestReleaseJournal.Pending pending) {
            if (testReleaseJournal == null)
                throw new IllegalStateException("test release journal is unavailable");
            try {
                testReleaseJournal.stage(pending);
            } catch (java.io.IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
        }

        public void resetWorlds() {
            worldReset.run();
        }

        public CompletionStage<Void> publish(MatchEvent event) {
            return events.publishEvent(event).thenApply(ignored -> null);
        }

        public void failed(Throwable failure) {
            plugin.getLogger().log(Level.WARNING, "Test Bingo resources remain owned", failure);
        }
    }

    /**
     * Clears the worker-side presentation before asking the proxy to transfer the player. Folia
     * entity tasks are asynchronous from this match coordinator; issuing both operations back to
     * back allowed the transfer to win occasionally, leaving flight enabled when the player reached
     * the lobby. The return request is therefore chained to the completed entity cleanup.
     */
    private void clearStateAndReturn(Player player) {
        clearStateAndReturn(player, () -> true);
    }

    private void clearStateAndReturn(Player player, java.util.function.BooleanSupplier current) {
        UUID id = player.getUniqueId();
        CompletableFuture<Void> cleared =
                scheduler.runEntityFuture(
                        player,
                        () -> {
                            if (!current.getAsBoolean()
                                    || plugin.getServer().getPlayer(id) != player) return;
                            sidebar.hide(player);
                            player.getInventory().clear();
                            SpectatorStateService.clear(player);
                            PlayerStateService.clearEffects(player);
                            PlayerStateService.resetVitals(player);
                            player.setGameMode(GameMode.ADVENTURE);
                        });
        cleared.whenComplete(
                (ignored, failure) -> {
                    if (failure != null) {
                        plugin.getLogger()
                                .log(
                                        java.util.logging.Level.WARNING,
                                        "Unable to clear Bingo player state before return "
                                                + player.getUniqueId(),
                                        failure);
                    }
                    if (current.getAsBoolean() && plugin.getServer().getPlayer(id) == player)
                        returnRouter.request(id, current);
                });
    }

    private void createNativeTeams() {
        if (!nativeTeamsAvailable) return;
        clearNativeTeams();
        try {
            for (TeamSnapshot team : manifest.teams()) {
                String scoreboardId = nativeTeamId(team.id());
                Team nativeTeam =
                        nativeTeams.replaceTeam(
                                scoreboardId,
                                team.name(),
                                team.colorName(),
                                team.colorCode(),
                                List.of(),
                                Team.OptionStatus.ALWAYS);
                nativeTeamOverlay.own(nativeTeam);
                nativeScoreboardTeams.put(team.id(), nativeTeam);
            }
        } catch (UnsupportedOperationException unsupported) {
            disableNativeTeams(unsupported);
            return;
        }
        for (PlayerSnapshot participant : manifest.participants()) {
            if (participant.role() == ParticipantRole.PLAYER) {
                syncNativePlayer(participant, participant.username());
            }
        }
    }

    private void syncNativePlayer(PlayerSnapshot participant, String username) {
        if (!nativeTeamsAvailable) return;
        if (participant.role() != ParticipantRole.PLAYER || participant.teamId() == null) return;
        Team target = nativeScoreboardTeams.get(participant.teamId());
        if (target == null || username == null || username.isBlank()) return;

        try {
            nativeTeamOverlay.assign(participant.uuid(), username, target);
        } catch (UnsupportedOperationException unsupported) {
            disableNativeTeams(unsupported);
        }
    }

    private void removeNativeParticipants(Set<UUID> playerIds) {
        if (!nativeTeamsAvailable) return;
        for (UUID playerId : playerIds) {
            try {
                nativeTeamOverlay.release(playerId);
            } catch (UnsupportedOperationException unsupported) {
                disableNativeTeams(unsupported);
                return;
            }
        }
    }

    private void clearNativeTeams() {
        if (!nativeTeamsAvailable) {
            nativeScoreboardTeams.clear();
            return;
        }
        nativeTeamOverlay.close();
        nativeScoreboardTeams.clear();
    }

    private void disableNativeTeams(UnsupportedOperationException unsupported) {
        if (!nativeTeamsAvailable) return;
        nativeTeamsAvailable = false;
        nativeTeams.markMutationUnsupported();
        try {
            nativeTeamOverlay.close();
        } catch (UnsupportedOperationException ignored) {
            // The same platform limitation may also reject cleanup operations.
        }
        nativeScoreboardTeams.clear();
        plugin.getLogger()
                .warning(
                        "Native Bingo team projection is unavailable on this platform; "
                                + "continuing without native scoreboard teams ("
                                + unsupported.getMessage()
                                + ")");
    }

    static String nativeTeamId(int teamId) {
        if (teamId < 0) throw new IllegalArgumentException("teamId must be non-negative");
        return "ccb_" + Integer.toString(teamId, 36);
    }

    private void cancelTasks() {
        if (preparation != null) preparation.close();
        if (respawnRecovery != null) respawnRecovery.close();
        teammateTeleports.close();
        for (UUID viewer : List.copyOf(spectatorTeleports.keySet()))
            cancelSpectatorTeleport(viewer);
        scatter.cancelPending();
        if (endTask != null) endTask.cancel();
        if (timerTask != null) timerTask.cancel();
        if (heartbeatTask != null) heartbeatTask.cancel();
        if (pvpTask != null) pvpTask.cancel();
        if (remixTask != null) remixTask.cancel();
        if (spectatorSyncTask != null) spectatorSyncTask.cancel();
        spectatorSyncTask = null;
        remixTask = null;
        hideTimerBossBar();
    }

    private void reconcileVisibility() {
        if (plugin instanceof BingoWorkerPlugin worker) worker.reconcilePlayerVisibility();
    }

    private void releaseVisibilityForTarget(UUID playerId) {
        if (plugin instanceof BingoWorkerPlugin worker) worker.releasePlayerVisibility(playerId);
    }

    private void clearVisibility() {
        for (UUID id : participants.keySet()) releaseVisibilityForTarget(id);
    }

    private void updateRunningTimer() {
        if (state() != MatchState.RUNNING) return;
        int remaining =
                Math.max(
                        0,
                        manifest.durationSeconds()
                                - (int) ((System.currentTimeMillis() - startedAtMillis) / 1000L));
        int elapsed = manifest.durationSeconds() - remaining;
        if (manifest.runMode() != MatchRunMode.DAILY
                && remaining > 0
                && fireworkSupply.shouldRefill(elapsed)) {
            forEachOnlineParticipant(
                    (player, snapshot) -> {
                        if (state() == MatchState.RUNNING
                                && snapshot.role() == ParticipantRole.PLAYER)
                            BingoFireworkSupply.give(player);
                    });
        }
        int graceRemaining =
                Math.max(
                        0,
                        manifest.runtimeRules().pvpGraceSeconds()
                                - (manifest.durationSeconds() - remaining));
        Component title =
                WorkerPresentationService.timerTitle(
                        manifest.runtimeRules().presentation(),
                        pvpEnabled,
                        remaining,
                        graceRemaining);
        updateTimerBossBar(title, remaining, manifest.durationSeconds());
        if (!pvpEnabled && graceRemaining >= 1 && graceRemaining <= 10) {
            Component warning =
                    message("bingo.pvp-countdown", "%time%", Integer.toString(graceRemaining));
            forEachOnlinePlayer(player -> player.sendActionBar(warning));
        }
    }

    void updateTimerBossBar(Component title, int remaining, int duration) {
        float progress = duration <= 0 ? 0F : Math.clamp(remaining / (float) duration, 0F, 1F);
        if (timerBossBar == null) {
            BossBar bar =
                    BossBar.bossBar(
                            title, progress, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
            timerBossBar = bar;
            forEachOnlinePlayer(player -> player.showBossBar(bar));
        } else {
            timerBossBar.name(title);
            timerBossBar.progress(progress);
        }
    }

    void hideTimerBossBar() {
        BossBar bar = timerBossBar;
        timerBossBar = null;
        if (bar != null) forEachOnlinePlayer(player -> player.hideBossBar(bar));
    }

    private void updateSidebar() {
        BingoResult result = scoring.result();
        MatchState currentState = state();
        forEachOnlineParticipant(
                (player, snapshot) -> sidebar.render(player, snapshot, result, currentState));
    }

    private void requestSidebarUpdate() {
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
        sidebar.render(player, viewer, scoring.result(), currentState);
    }

    private Component message(String key, String... replacements) {
        return WorkerPresentationService.message(
                manifest.runtimeRules().presentation(), key, replacements);
    }

    private BingoTaskSpec taskAt(int cellIndex) {
        return taskAt(cellIndex, null);
    }

    private BingoTaskSpec taskAt(int cellIndex, UUID playerId) {
        return tasksSnapshot(playerId).stream()
                .filter(task -> task.cellIndex() == cellIndex)
                .findFirst()
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Missing Bingo task for cell " + cellIndex));
    }

    private TeamSnapshot resolveWinner(BingoResult result) {
        Integer winnerId = result.winnerTeamId();
        return winnerId == null ? null : teams.get(winnerId);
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

    private void setPvp(boolean enabled) {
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

    private long elapsedTicks() {
        return Math.max(0L, (System.currentTimeMillis() - startedAtMillis) / 50L);
    }

    private int onlineParticipantCount() {
        int online = 0;
        for (UUID playerId : participants.keySet()) {
            if (plugin.getServer().getPlayer(playerId) != null) online++;
        }
        return online;
    }

    private void forEachOnlinePlayer(java.util.function.Consumer<Player> action) {
        List<Player> online = new ArrayList<>();
        for (UUID playerId : participants.keySet()) {
            Player player = plugin.getServer().getPlayer(playerId);
            if (player != null) online.add(player);
        }
        for (Player player : online) scheduler.runEntity(player, () -> action.accept(player));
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
