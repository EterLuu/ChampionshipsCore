package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.framework.KitAndEquipmentTrait;
import ink.ziip.championshipscore.core.game.framework.PhaseGraph;
import ink.ziip.championshipscore.core.game.framework.RespawnAndSpectateTrait;
import ink.ziip.championshipscore.core.game.framework.RoundCountdownTrait;
import ink.ziip.championshipscore.core.game.framework.SpatialTriggerTrait;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.game.venue.PairedCopyVenue;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.player.ChampionshipPlayer;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.test.TestTelemetryPublisher;
import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.template.MatchWorld;
import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.CustomAdmissionRules;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameFlow;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.InteractiveArenaListener;
import ink.ziip.championshipscore.spi.game.LocatorBarProvider;
import ink.ziip.championshipscore.spi.game.MatchDriver;
import ink.ziip.championshipscore.spi.game.SidebarContributor;
import ink.ziip.championshipscore.spi.game.SpectateMenuDescriptor;
import ink.ziip.championshipscore.spi.game.SubArenaCapable;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/** Shared map, connection and run lifecycle. Only the concrete slot is registered with services. */
public abstract class SlotLifecycle<C extends BaseGameConfig>
        implements MatchDriver<ChampionshipTeam>,
                SidebarContributor<SidebarContribution>,
                SubArenaCapable,
                CustomAdmissionRules,
                InteractiveArenaListener,
                LocatorBarProvider,
                SpectateMenuDescriptor<ChampionshipTeam> {
    protected final RuntimePlugin plugin;
    protected final BukkitScheduler scheduler;

    protected final PlayerManager playerManager;
    protected GameTimerBar timerBar = new GameTimerBar(this);
    private GameAudience audience = new GameAudience(this);

    public GameAudience audience() {
        return audience;
    }

    private ParticipantRecovery recovery = new ParticipantRecovery(this);

    public final ParticipantRecovery recovery() {
        return recovery;
    }

    private final GamePreload preload;

    public final GamePreload preload() {
        if (preload == null)
            throw new IllegalStateException("Remote matches have no local preload");
        return preload;
    }

    private volatile GameRun run = new GameRun(this, GameRunMode.GAME);
    private ArenaSelection arenaSelection = ArenaSelection.auto();
    private volatile long startGeneration;

    private final GameMapLifecycle mapLifecycle;
    private volatile boolean disposed;
    private ParticipantCallbacks participantCallbacks;

    /**
     * Duration (seconds) of the optional rule-introduction phase preceding the normal preparation.
     */
    protected static final int INTRODUCTION_DURATION = 90;

    protected CountdownBlockDisappearance countdownBlockDisappearance;

    protected C gameConfig;
    private C definition;
    private boolean consumableWorld;

    public final C mapDefinition() {
        return definition == null ? getGameConfig() : definition;
    }

    public final MapTemplateId templateId() {
        return new MapTemplateId(gameTypeEnum, mapDefinition().getConfigName());
    }

    public final boolean hasPublishedTemplate() {
        return mapLifecycle != null
                && TemplateConsumptionMode.isTemplateManaged(gameTypeEnum)
                && gameConfig != null
                && gameConfig.getConfigName() != null
                && plugin.getWorldManager().published(templateId());
    }

    public final boolean usesTemplateWorld() {
        return definition != null;
    }

    public final boolean usesConsumableWorld() {
        return usesTemplateWorld() && consumableWorld;
    }

    public final int getGridDeltaX() {
        return gameConfig.getGridDeltaX();
    }

    public final int getGridDeltaZ() {
        return gameConfig.getGridDeltaZ();
    }

    public final String getActiveRuntimeWorldName() {
        return gameConfig.getActiveRuntimeWorldName();
    }

    private volatile GameStageEnum gameStageEnum;
    private volatile boolean initialized;
    private PhaseGraph<GameStageEnum> graph;
    private RoundCountdownTrait countdown;
    private SpatialTriggerTrait spatial;
    private KitAndEquipmentTrait equipmentKit;
    private RespawnAndSpectateTrait respawns;

    protected final RoundCountdownTrait countdown() {
        phases();
        return countdown;
    }

    protected final SpatialTriggerTrait triggers() {
        if (spatial == null) spatial = new SpatialTriggerTrait();
        return spatial;
    }

    protected final KitAndEquipmentTrait kits() {
        if (equipmentKit == null) equipmentKit = new KitAndEquipmentTrait();
        return equipmentKit;
    }

    public final RespawnAndSpectateTrait recoveryMechanic() {
        if (respawns == null) respawns = new RespawnAndSpectateTrait(slot(), plugin);
        return respawns;
    }

    protected final PhaseGraph<GameStageEnum> configuredPhases() {
        if (graph == null) {
            countdown = new RoundCountdownTrait();
            graph =
                    new PhaseGraph<GameStageEnum>(GameStageEnum::allows)
                            .attach(countdown)
                            .attach(triggers())
                            .attach(kits())
                            .attach(recoveryMechanic());
            for (var stage : GameStageEnum.values()) {
                graph.phase(
                        stage,
                        () -> {
                            if (stage == GameStageEnum.WAITING) initialized = true;
                            gameStageEnum = stage;
                            if (stage == GameStageEnum.PROGRESS) run.started = true;
                            if (run != null) graph.onCleanup(run::cancelPhase);
                        },
                        () -> run.preparation.tick(stage),
                        () -> {});
            }
        }
        return graph;
    }

    protected final PhaseGraph<GameStageEnum> phases() {
        configuredPhases();
        // A restored arena can already have a stage and scheduled work before attachment.
        if (graph.current() != gameStageEnum && !disposed) {
            if (graph.current() != null) graph.reset();
            graph.transitionTo(gameStageEnum);
        }
        return graph;
    }

    protected abstract void releaseSession();

    protected final void detachGraph() {
        graph = null;
        countdown = null;
        spatial = null;
        equipmentKit = null;
        respawns = null;
    }

    protected final ArenaSelection pendingSelection() {
        return arenaSelection == null ? ArenaSelection.auto() : arenaSelection;
    }

    /** Create fresh helpers for each session before attaching its phase graph. */
    protected final void newSessionResources() {
        if (graph != null) graph.dispose();
        detachGraph();
        timerBar = new GameTimerBar(this);
        audience = new GameAudience(this);
        recovery = new ParticipantRecovery(this);
        countdownBlockDisappearance = new CountdownBlockDisappearance(plugin, this);
    }

    protected int telemetryRound() {
        return getExecutionContext().roundNumber();
    }

    private boolean telemetryEnabled() {
        return plugin != null
                && ((Boolean.TRUE.equals(CCConfig.TEST_ENABLED)
                                && plugin.getTestSessionManager() != null)
                        || plugin.hasOnlineFormalBots());
    }

    public final void publishTestState(Player player) {
        if (telemetryEnabled() && player != null) {
            boolean held =
                    plugin.getGameManager() != null
                            && plugin.getGameManager().getNextRoundHoldArea(player.getUniqueId())
                                    == this;
            TestTelemetryPublisher.publish(
                    plugin,
                    slot(),
                    player,
                    telemetryRound(),
                    held ? "HELD_INTERMISSION" : getGameStageEnum().name(),
                    null);
        }
    }

    public final void publishTestState() {
        if (!telemetryEnabled()) return;
        for (var id : audience().viewers()) publishTestState(plugin.getServer().getPlayer(id));
    }

    final void publishTimer(int remaining) {
        if (!telemetryEnabled()) return;
        for (var id : audience().viewers())
            TestTelemetryPublisher.publish(
                    plugin,
                    slot(),
                    plugin.getServer().getPlayer(id),
                    telemetryRound(),
                    getGameStageEnum().name(),
                    remaining);
    }

    protected GameTypeEnum gameTypeEnum;

    /** Concrete identity used by external registries. */
    protected abstract ArenaSlot<C> slot();

    protected SlotLifecycle(
            RuntimePlugin plugin, GameTypeEnum gameTypeEnum, C gameConfig, boolean local) {
        this.playerManager = plugin.getPlayerManager();

        this.gameStageEnum = local ? GameStageEnum.WAITING : GameStageEnum.END;
        initialized = local;
        this.plugin = plugin;

        this.scheduler = plugin.getServer().getScheduler();
        this.gameTypeEnum = gameTypeEnum;

        this.gameConfig = gameConfig;
        if (!local) {
            preload = null;
            countdownBlockDisappearance = null;
            mapLifecycle = null;

            return;
        }
        preload = new GamePreload(this);
        this.countdownBlockDisappearance = new CountdownBlockDisappearance(plugin, this);
        this.mapLifecycle = new GameMapLifecycle(this);
    }

    /** Observe the current restore without giving the caller ownership of its completion. */
    public final CompletableFuture<Boolean> mapOperationSnapshot() {
        return activeMapOperation().copy();
    }

    private CompletableFuture<Boolean> activeMapOperation() {
        return mapLifecycle == null
                ? CompletableFuture.completedFuture(true)
                : mapLifecycle.activeOperation();
    }

    private CompletableFuture<Boolean> resetGame() {
        unbindEvents();
        invalidateParticipantCallbacks();
        arenaSelection = ArenaSelection.auto();
        cancelIntroduction();
        cancelFinalCountdown();
        if (countdownBlockDisappearance != null) countdownBlockDisappearance.restore();
        ResourceCleanup.run(
                () -> {
                    if (!awaitingWorlds) resetArea();
                },
                timerBar::clear,
                this::releaseSession);

        // An asynchronous map restore owns the transition back to WAITING once its world is loaded.
        CompletableFuture<Boolean> restore = activeMapOperation();
        if (!restore.isDone()
                || restore.isCompletedExceptionally()
                || !Boolean.TRUE.equals(restore.getNow(false))) return restore;
        transitionTo(GameStageEnum.WAITING);
        logGame(
                Level.INFO,
                MessageConfig.logText("logs.games.common.session.flow-tag"),
                MessageConfig.logText("logs.games.common.session.reset-complete"));
        onArenaReady();
        return restore;
    }

    /** A failed rebuild can be retried only while the same empty slot remains blocked. */
    final CompletableFuture<Boolean> retryReset(GameRun idle) {
        if (!ownsRun(idle) || getGameStageEnum() == GameStageEnum.WAITING)
            return CompletableFuture.completedFuture(true);
        var operation = activeMapOperation();
        if (!operation.isDone()) return operation.copy();
        if (getGameStageEnum() != GameStageEnum.END)
            return CompletableFuture.completedFuture(false);
        return resetGame().copy();
    }

    /** Single-use remote handles retire after synchronous reset and roster release. */
    protected void onArenaReady() {}

    /** Permanently releases listeners and UI owned by this instance when its manager unloads it. */
    public void dispose() {
        if (disposed) return;
        disposed = true;
        arenaSelection = ArenaSelection.auto();
        GameRun closing = run;
        boolean retry = closing.beginRestoreRetry();
        try {
            ResourceCleanup.run(
                    this::invalidateParticipantCallbacks,
                    () -> {
                        if (graph != null) graph.dispose();
                    },
                    this::unbindEvents,
                    () -> closing.finish(RunResult.ABORTED),
                    () -> {
                        if (plugin.getGameManager() != null) {
                            releaseAllSpectators();
                            plugin.getGameManager()
                                    .getSpectatorManager()
                                    .routes()
                                    .forgetArea(slot());
                            for (UUID uuid : getParticipantUniqueIds()) {
                                Player online = Bukkit.getPlayer(uuid);
                                if (online != null
                                        && plugin.getGameManager().getBasePlayerArea(uuid) == this)
                                    recovery().returnToLobby(online);
                            }
                            plugin.getGameManager().releaseInstanceParticipants(slot());
                        }
                    },
                    () -> {
                        if (mapLifecycle != null) mapLifecycle.dispose();
                    },
                    this::cancelIntroduction,
                    this::cancelFinalCountdown,
                    () -> {
                        if (countdownBlockDisappearance != null)
                            countdownBlockDisappearance.restore();
                    },
                    () -> closing.settlement.close(),
                    () -> timerBar.clear(),
                    this::releaseSession,
                    this::releaseWorlds);
        } catch (RuntimeException | Error failure) {
            closing.restored(false, failure);
            throw failure;
        }
        // A single-use remote instance can retire from onArenaReady while releaseRun is active.
        if (retry || !closing.settlement.releasing()) closing.restored(true, null);
    }

    /**
     * Landing points that must be warm before preparation starts. Games with replicas override
     * this.
     */
    protected Collection<Location> getStartPreloadLocations() {
        return List.of();
    }

    /**
     * Starts preparation only after all landing chunks are loaded and ticketed. Must be called on
     * main.
     */
    protected final void startGamePreparationAfterPreload() {
        startGeneration++;
        var owner = run;
        onLoading();
        if (ownsRun(owner) && getGameStageEnum() == GameStageEnum.LOADING) preload().begin();
    }

    protected void onLoading() {}

    final void prepareAfterPreload() {
        if (isFormalEventRun())
            run.scores.recordStarters(
                    getParticipantUniqueIds(), id -> Bukkit.getPlayer(id) != null);
        var owner = run;
        recovery.resumeForAdmission();
        if (!ownsRun(owner)) return;
        resetParticipants();
        if (ownsRun(owner)) startGamePreparation();
    }

    /** Publish the failed admission before releasing its participants and arena. */
    public final void failCurrentRun(Throwable failure) {
        if (disposed || getGameStageEnum() == GameStageEnum.WAITING) return;
        logGame(Level.SEVERE, "Lifecycle", failure.toString());
        GameRun failed = run;
        failed.finish(RunResult.FAILED);
        if (ownsRun(failed)) {
            try {
                abortAndReset().whenComplete(failed::restored);
            } catch (RuntimeException resetFailure) {
                failed.restored(false, resetFailure);
                throw resetFailure;
            }
        }
    }

    public final void prepareArenaSelection(@NotNull ArenaSelection selection) {
        if (getGameStageEnum() != GameStageEnum.WAITING) {
            throw new IllegalStateException(
                    MessageConfig.codeText("games.common.start.arena-selection.instance-busy"));
        }
        arenaSelection = Objects.requireNonNull(selection);
    }

    public final @NotNull List<Integer> getSelectedArenaIndices(int arenaCount) {
        var session = slot().activeSession();
        return session == null ? pendingSelection().resolve(arenaCount) : session.activeSubArenas();
    }

    protected void resetParticipants() {
        recovery.resetParticipants();
    }

    public void addPlayerPoints(UUID uuid, double points) {
        addPlayerPoints(uuid, points, null);
    }

    public void addPlayerPoints(UUID uuid, double points, @Nullable String reason) {
        if (uuid == null) {
            logGame(
                    Level.WARNING,
                    MessageConfig.logText("logs.games.common.points.tag"),
                    MessageConfig.logText(
                            "logs.games.common.points.missing-player", formatPointChange(points)));
            return;
        }
        if (award(uuid, points, reason, false)) {
            var teams = plugin == null ? null : plugin.getTeamManager();
            onTeamOrPlayerPointsAwarded(
                    teams == null ? null : teams.getTeamByPlayer(uuid),
                    uuid,
                    points,
                    reason,
                    false);
        }
    }

    public void addPlayerPointsToAllTeamMembers(ChampionshipTeam championshipTeam, int points) {
        addPlayerPointsToAllTeamMembers(championshipTeam, (double) points, null);
    }

    public void addPlayerPointsToAllTeamMembers(
            ChampionshipTeam championshipTeam, int points, @Nullable String reason) {
        addPlayerPointsToAllTeamMembers(championshipTeam, (double) points, reason);
    }

    public void addPlayerPointsToAllTeamMembers(
            ChampionshipTeam championshipTeam, double points, @Nullable String reason) {
        if (championshipTeam == null || championshipTeam.getMembers().isEmpty()) return;
        addSharedTeamPoints(
                championshipTeam,
                championshipTeam.getMembers(),
                points * championshipTeam.getMembers().size(),
                reason);
    }

    /**
     * Splits {@code totalTeamPoints} evenly across {@code recipients} and emits one team-total
     * score notification for focused spectators.
     */
    public void addSharedTeamPoints(
            ChampionshipTeam championshipTeam,
            Collection<UUID> recipients,
            double totalTeamPoints,
            @Nullable String reason) {
        if (championshipTeam == null
                || recipients == null
                || recipients.isEmpty()
                || totalTeamPoints <= 0) return;
        double perMember = totalTeamPoints / recipients.size();
        int awardedCount = 0;
        for (UUID id : recipients) if (award(id, perMember, reason, true)) awardedCount++;
        if (awardedCount > 0)
            onTeamOrPlayerPointsAwarded(
                    championshipTeam, null, perMember * awardedCount, reason, true);
    }

    /** Once per accepted award, including a single notification for a whole team. */
    protected void onTeamOrPlayerPointsAwarded(
            @Nullable ChampionshipTeam team,
            @Nullable UUID earner,
            double points,
            @Nullable String reason,
            boolean teamAward) {
        if (team == null
                || points <= 0
                || (!teamAward && points < 15)
                || plugin == null
                || plugin.getGameManager() == null) return;
        var manager = plugin.getGameManager().getSpectatorManager();
        if (manager != null) manager.notifyScore(slot(), team, earner, points);
    }

    private boolean award(UUID uuid, double points, @Nullable String reason, boolean teamAward) {
        if (!run.scores.award(uuid, points)) return false;
        var pm = plugin != null ? plugin.getPlayerManager() : null;
        logGame(
                Level.INFO,
                MessageConfig.logText("logs.games.common.points.tag"),
                MessageConfig.logText(
                        "logs.games.common.points.change",
                        pm != null ? pm.getPlayerName(uuid) : uuid.toString(),
                        uuid,
                        formatPointChange(points)));
        Player online = plugin == null ? null : Bukkit.getPlayer(uuid);
        if (online == null) return true;
        var sidebar = plugin.getSidebarManager();
        if (sidebar != null) sidebar.invalidateScore(uuid);
        double multiplier = scoreMultiplier();
        audience().score(online, points, multiplier, teamAward, reason);
        return true;
    }

    private double scoreMultiplier() {
        if (plugin == null
                || getRunMode() != GameRunMode.EVENT
                || !Boolean.TRUE.equals(CCConfig.WEIGHTED_SCORE)) return 1D;
        var ranks = plugin.getRankManager();
        if (ranks == null) return 1D;
        int order = ranks.getGameOrder(gameTypeEnum);
        double effective =
                ranks.getPointMultiple(order > 0 ? order : ranks.getRound() + 1)
                        * ranks.getGameWeight(gameTypeEnum);
        return Double.isFinite(effective) && effective > 0 && Math.abs(effective - 1D) > 1e-6
                ? effective
                : 1D;
    }

    static Component scorePill(
            double base, double multiplier, boolean team, @Nullable String reason) {
        String amount = formatPointChange(base * multiplier);
        Component pill =
                LegacyText.component(
                        team
                                ? MessageConfig.codeText(
                                        "games.common.team-points-actionbar", amount)
                                : MessageConfig.codeText("games.common.points-actionbar", amount));
        if (multiplier != 1D)
            pill =
                    pill.append(
                            LegacyText.component(
                                    MessageConfig.codeText(
                                            "games.common.points-weight",
                                            LegacyText.formatPoints(base),
                                            java.math.BigDecimal.valueOf(multiplier)
                                                    .setScale(6, java.math.RoundingMode.HALF_UP)
                                                    .stripTrailingZeros()
                                                    .toPlainString())));
        if (reason != null && !reason.isBlank())
            pill =
                    pill.append(
                            ComponentTemplates.render(
                                    MessageConfig.codeText("games.common.points-reason"),
                                    Map.of("%reason%", Component.text(reason))));
        return pill;
    }

    public double playerPoints(UUID id) {
        return run.scores.points(id);
    }

    /** Immutable result snapshot for non-formal settlement layers such as DAILY. */
    public Map<UUID, Double> getPlayerPointsSnapshot() {
        return run.scores.snapshot();
    }

    protected void logGame(Level level, String event, String message) {
        String area =
                gameConfig == null || gameConfig.getAreaName() == null
                        ? "-"
                        : gameConfig.getAreaName();
        var current = getGameStageEnum();
        String stage = current == null ? "-" : current.name();
        if (!initialized && current == GameStageEnum.END)
            stage = MessageConfig.codeText("games.common.initializing");
        String formatted = LogText.formatGameLog(gameTypeEnum, area, stage, event, message);
        boolean importantFlow =
                Level.INFO.equals(level)
                        && MessageConfig.logText("logs.games.common.session.flow-tag").equals(event)
                        && (message.startsWith(
                                        MessageConfig.logText("logs.games.common.session.started"))
                                || message.startsWith(
                                        MessageConfig.logText("logs.games.common.session.ended")));
        if (importantFlow && plugin != null && plugin.getLogManager() != null)
            plugin.getLogManager().important(formatted);
        else if (plugin != null && plugin.getLogger() != null)
            plugin.getLogger().log(level, formatted);
    }

    private static String formatPointChange(double points) {
        return (points >= 0 ? "+" : "") + LegacyText.formatPoints(points);
    }

    protected void forEachSettlementRecipient(
            java.util.function.BiConsumer<UUID, ChampionshipTeam> submit) {
        for (UUID id : settlementRecipients()) submit.accept(id, null);
    }

    /**
     * Players who receive a settlement row: everyone with non-zero points and, in formal events
     * only, every current formal-team participant who was online at the start or at settlement, so
     * a player who took part and scored 0 is still recorded. Call on the main thread.
     */
    protected final @NotNull Set<UUID> settlementRecipients() {
        return run.scores.recipients(
                isFormalEventRun(),
                getParticipantUniqueIds(),
                id -> Bukkit.getPlayer(id) != null,
                id -> plugin.getTeamManager().getFormalTeamByPlayer(id) != null);
    }

    public double getTeamPoints(ChampionshipTeam championshipTeam) {
        return run.scores.total(championshipTeam);
    }

    public GameStageEnum getGameStageEnum() {
        return disposed ? GameStageEnum.END : gameStageEnum;
    }

    public GameTypeEnum getGameTypeEnum() {
        return gameTypeEnum;
    }

    public GameRunMode getRunMode() {
        return run.context.runMode();
    }

    public GameExecutionContext getExecutionContext() {
        return run.context;
    }

    public final void applyExecutionContext(@NotNull GameExecutionContext context) {
        if (getRunMode() != context.runMode())
            throw new IllegalArgumentException("Run mode mismatch");
        boolean newRound = run.context.roundNumber() != context.roundNumber();
        run.context = context;
        if (newRound) publishTestState();
    }

    public final GameRun currentRun() {
        return run;
    }

    /** Acquire once during admission. Standalone and test games always start fresh. */
    public final <T> T roundHistory(Class<T> type, java.util.function.Supplier<T> create) {
        var context = getExecutionContext();
        return context.formalEvent()
                ? plugin.getScheduleManager().roundHistory(gameTypeEnum, context, type, create)
                : create.get();
    }

    public boolean isEventRun() {
        return run.context.flow() != GameFlow.STANDALONE;
    }

    public boolean isFormalEventRun() {
        return run.context.formalEvent();
    }

    public boolean isTestRun() {
        return run.context.test();
    }

    public void prepareRunMode(@NotNull GameRunMode mode) {
        if (getGameStageEnum() != GameStageEnum.WAITING || disposed)
            throw new IllegalStateException("Cannot admit an active or disposed slot");
        GameRun previous = run;
        previous.retire();
        if (graph != null) graph.reset();
        run = new GameRun(this, mode);
        if (!previous.settlement.releasing()) {
            previous.finish(RunResult.ABORTED);
            previous.restored(true, null);
        }
    }

    private void unbindEvents() {
        if (plugin != null && plugin.getGameManager() != null) {
            var router = plugin.getGameManager().getEventRouter();
            if (router != null) router.unbind(slot());
        }
    }

    public void onWorldMounted() {}

    public void onWorldDemand() {}

    private ArenaLease runLease;
    private ArenaLease auxiliaryLease;

    protected final boolean introductionRequested() {
        return run.preparation.introductionRequested();
    }

    public List<MapTemplateId> formalAuxiliaryTemplates() {
        return List.of();
    }

    protected CompletableFuture<Void> auxiliaryReadiness() {
        return auxiliaryLease.ready();
    }

    protected ArenaLease acquireAuxiliaryWorlds() {
        return ArenaLease.empty();
    }

    protected void onWorldReleased() {}

    private boolean awaitingWorlds;

    /** External owners (editors and schedules) close their own reservation. */
    public final ArenaLease acquireArenaWorlds() {
        if (mapLifecycle == null) return ArenaLease.empty();
        if (disposed || eventWorlds().stream().anyMatch(EphemeralWorldClone::reserved))
            throw new IllegalStateException("Unavailable arena");
        return plugin.getWorldManager().virtualization().acquire(eventWorlds());
    }

    // Template projection reconstructs the same concrete config type in the mounted world.
    @SuppressWarnings("unchecked")
    private C projectedConfig(BaseGameConfig projected) {
        return (C) gameConfig.getClass().cast(projected);
    }

    private ArenaLease acquireMatchWorld() {
        var owner = getExecutionContext();
        MatchWorld scheduled =
                owner.formalEvent() && plugin.getScheduleManager() != null
                        ? plugin.getScheduleManager().matchWorld(slot(), owner)
                        : null;
        if (scheduled == null && !hasPublishedTemplate()) return acquireArenaWorlds();
        var id = templateId();
        var match = scheduled != null ? scheduled : MatchWorld.acquire(plugin, List.of(id));
        try {
            var projected =
                    projectedConfig(match.project(mapDefinition(), id, owner.roundNumber()));
            var reservation = match.retain();
            definition = gameConfig;
            gameConfig = projected;
            consumableWorld = match.isConsumable();
            return reservation;
        } finally {
            if (scheduled == null) match.close();
        }
    }

    protected final boolean beginLoading(Runnable mountedConfigReady) {
        if (runLease != null || disposed) return false;
        var lease = acquireMatchWorld();
        runLease = lease;
        try {
            auxiliaryLease = acquireAuxiliaryWorlds();
            if (worldReadiness().isCompletedExceptionally()) {
                releaseWorlds();
                return false;
            }
            mountedConfigReady.run();
            awaitingWorlds = true;
            transitionTo(GameStageEnum.LOADING);
            return true;
        } catch (RuntimeException failure) {
            releaseWorlds();
            throw failure;
        }
    }

    final CompletableFuture<Void> worldReadiness() {
        return runLease == null
                ? CompletableFuture.completedFuture(null)
                : CompletableFuture.allOf(runLease.ready(), auxiliaryReadiness());
    }

    final void worldsReady() {
        awaitingWorlds = false;
        if (usesTemplateWorld()) onWorldMounted();
        onWorldDemand();
        prepareMountedRun();
    }

    /** Build world-bound match geometry only after all dimensions have mounted. */
    protected void prepareMountedRun() {}

    private void releaseWorlds() {
        var previous = runLease;
        runLease = null;
        awaitingWorlds = false;
        if (definition != null) {
            gameConfig = definition;
            definition = null;
        }
        consumableWorld = false;
        var auxiliary = auxiliaryLease;
        auxiliaryLease = null;
        ResourceCleanup.run(
                () -> {
                    if (previous != null) onWorldReleased();
                },
                () -> {
                    if (auxiliary != null) auxiliary.close();
                },
                () -> {
                    if (previous != null) previous.close();
                });
    }

    public Set<String> eventWorlds() {
        return Set.of(getWorldName());
    }

    protected final void transitionTo(GameStageEnum next) {
        synchronized (this) {
            var previous = gameStageEnum;
            if (previous == next) return;
            if (!previous.allows(next))
                throw new IllegalStateException(
                        "Invalid stage transition " + previous.name() + " -> " + next.name());
            // A released session has already disposed its graph. Keep the idle slot detached.
            if (next == GameStageEnum.WAITING && graph == null) {
                gameStageEnum = next;
                initialized = true;
            } else phases().transitionTo(next);
            if (next == GameStageEnum.WAITING) {
                releaseWorlds();
                unbindEvents();
            }
        }
        publishTestState();
        if (plugin.getSidebarManager() != null) plugin.getSidebarManager().invalidateAll();
        if (next == GameStageEnum.PREPARATION && plugin.getGameManager() != null)
            plugin.getGameManager().getSpectatorManager().routes().focusOn(slot());
    }

    public CompletableFuture<Boolean> loadMap(World.Environment environment) {
        return localMap().loadMap(environment);
    }

    /** Loads the published template, or preserves the editable world of an unpublished map. */
    public final CompletableFuture<Boolean> loadPublishedMapOrDraft(World.Environment environment) {
        return localMap().loadPublishedMapOrDraft(environment);
    }

    /**
     * True only when every instance backed by this same world is idle and the map can be reloaded
     * safely.
     */
    public boolean canSaveMap() {
        if (getGameStageEnum() != GameStageEnum.WAITING || hasPendingPreparation()) return false;
        ArenaSlotManager<?, ?> manager = plugin.getGameManager().getAreaManager(gameTypeEnum);
        if (manager == null) return true;
        return manager.getRuntimeInstances().stream()
                .filter(instance -> getWorldName().equals(instance.getWorldName()))
                .allMatch(
                        instance ->
                                instance.getGameStageEnum() == GameStageEnum.WAITING
                                        && !instance.hasPendingPreparation());
    }

    public CompletableFuture<Boolean> saveMap(World.Environment environment) {
        return localMap().saveMap(environment);
    }

    public Location getLobbyLocation() {
        return CCConfig.lobbyLocation();
    }

    /** True while the visible result phase still owns the participant roster. */
    public boolean isPostGamePending() {
        return run.settlement.pending();
    }

    /** A reconnect during a formal countdown still belongs to the previous mounted cell. */
    private Location scheduledWaitingSpawn(Player player) {
        var schedule = plugin.getScheduleManager();
        return schedule == null ? null : schedule.waitingSpawn(slot(), player.getUniqueId());
    }

    protected final Location roundWaitingSpawn(Player player) {
        var previous = scheduledWaitingSpawn(player);
        return previous != null ? previous : getSpectatorSpawnLocation();
    }

    protected void restoreArenaWaitingLocation(Player player) {
        var previous = scheduledWaitingSpawn(player);
        var destination = previous != null ? previous : getSpectatorSpawnLocation();
        if (destination == null || destination.getWorld() == null) return;
        if (destination.getWorld().equals(player.getWorld())
                && player.getY() >= player.getWorld().getMinHeight()
                && (previous == null
                        || !gameTypeEnum.internalArenas()
                        || player.getLocation().distanceSquared(destination) < 1)) return;
        if (isManagedSpectator(player)) teleportSpectatorAsync(player, destination);
        else player.teleport(destination);
    }

    public final boolean isRoundTransitionPending() {
        return run.nextRound;
    }

    protected void onParticipantCleared(Player player) {}

    /** Opens the result-display phase without releasing players or rebuilding the arena. */
    protected final void beginPostGameSettlement() {
        run.settlement.begin();
    }

    public final void completePostGame(boolean nextEventRound) {
        run.settlement.release(nextEventRound);
    }

    /** Binds a deferred operation to this admission, even when the same arena is reused. */
    public final java.util.function.BooleanSupplier currentRunGuard() {
        return run::isCurrent;
    }

    final boolean ownsRun(GameRun expected) {
        return !disposed && run == expected;
    }

    final void releaseRun(GameRun releasing) {
        if (!ownsRun(releasing)) return;
        try {
            releaseParticipants(releasing);
        } catch (RuntimeException failure) {
            // The admission may still be registered. A retry must release it before rebuilding.
            releasing.restored(false, failure);
            throw failure;
        }
        if (!ownsRun(releasing)) {
            releasing.restored(true, null);
            return;
        }

        CompletableFuture<Boolean> restore;
        try {
            restore = resetGame();
        } catch (RuntimeException | Error failure) {
            finishRelease(releasing, CompletableFuture.failedFuture(failure));
            throw failure;
        }
        finishRelease(releasing, restore);
    }

    private void finishRelease(GameRun releasing, CompletableFuture<Boolean> restore) {
        GameRun idle = null;
        if (run == releasing) {
            idle = new GameRun(this, GameRunMode.GAME);
            run = idle;
        }
        var lease = runLease;
        var completed =
                restore.whenComplete(
                        (ok, error) -> {
                            if (lease != null && lease == runLease) releaseWorlds();
                        });
        releasing.released(completed, idle);
    }

    private void releaseParticipants(GameRun releasing) {
        // The registry and spectator routes are empty by the time a restored slot becomes idle.
        var viewers = telemetryEnabled() ? audience().viewers() : Set.<UUID>of();
        int round = viewers.isEmpty() ? 1 : telemetryRound();
        releasing.retire();
        if (!ownsRun(releasing)) return;
        if (releasing.nextRound)
            plugin.getGameManager().getSpectatorManager().routes().hold(slot());
        else {
            recovery.returnParticipants();
            if (ownsRun(releasing)) releaseAllSpectators();
        }
        if (ownsRun(releasing)) plugin.getGameManager().releaseInstanceParticipants(slot());
        if (ownsRun(releasing) && releasing.context.runMode() == GameRunMode.DAILY)
            plugin.getDailyManager().releaseSession(slot());
        if (ownsRun(releasing)
                && releasing.context.formalEvent()
                && FinaleGameRegistry.isRegistered(gameTypeEnum))
            TestTelemetryPublisher.publishFormalBotLobbyAll(plugin, "WAITING");
        if (ownsRun(releasing))
            for (var id : viewers) {
                if (plugin.getGameManager().getNextRoundHoldArea(id) != this)
                    TestTelemetryPublisher.publish(
                            plugin,
                            slot(),
                            plugin.getServer().getPlayer(id),
                            round,
                            "WAITING",
                            null);
            }
    }

    /** Game-specific release, performed while the old roster is still available. */
    protected void onPostGameSettlement(boolean nextEventRound) {}

    public boolean isIntroductionPhase() {
        return run.preparation.isIntroductionActive();
    }

    /** Whether participants should be held in place during the final five-second countdown. */
    public boolean freezeMovementDuringCountdown() {
        return true;
    }

    public void setIntroductionEnabledForNextStart(boolean enabled) {
        run.preparation.setIntroductionEnabled(enabled);
    }

    /**
     * Runs the optional rule-introduction phase. When the game provides at least one rule section,
     * every player is teleported to its introduction spawn, falling back to the spectator spawn
     * when no dedicated point is configured. Players remain in PREPARATION and use adventure mode
     * while the rule sections are broadcast one at a time in chat over {@link
     * #getIntroductionDurationSeconds()} seconds; afterwards {@code onComplete} (the normal
     * preparation: spawn assignment + countdown) runs. Without rules the introduction is skipped
     * and {@code onComplete} runs immediately.
     */
    protected void startGameIntroduction(@NotNull Runnable onComplete) {
        run.preparation.startIntroduction(onComplete);
    }

    protected List<List<String>> getIntroductionRules() {
        return plugin.getConfigurationManager().introductions().sections(getGameTypeEnum());
    }

    /** Interactive lessons replace the rule sections, so scoring is announced once beside them. */
    protected List<String> getScoringSummary() {
        var manager = plugin.getConfigurationManager();
        return manager == null
                ? List.of()
                : manager.introductions().schedulePoints(getGameTypeEnum());
    }

    /** Duration is captured by the shared preparation request, including interactive lessons. */
    public final int introductionSeconds() {
        return getIntroductionDurationSeconds();
    }

    protected int getIntroductionDurationSeconds() {
        return INTRODUCTION_DURATION;
    }

    protected final void replayIntroductionTo(@NotNull Player player) {
        run.preparation.replayIntroductionTo(player);
    }

    /** Interactive lessons own mechanic cues; lobby rules need not be repeated at the arena. */
    protected boolean isInteractiveIntroduction() {
        return false;
    }

    public final boolean isInteractiveIntroductionPhase() {
        return isInteractiveIntroduction();
    }

    /** Local reservations retain flight until admission. Remote routing owns its own return. */
    public boolean retainsParticipantSpectatorsForNextRound() {
        return true;
    }

    /**
     * Background preparation also reserves a waiting instance for lifecycle and reload handling.
     */
    public boolean hasPendingPreparation() {
        return false;
    }

    /** A waiting slot may already be reserved for a specific upcoming round. */
    public boolean mayStart(@NotNull GameExecutionContext context) {
        return !hasPendingPreparation();
    }

    public void prepareParticipantForNextRound(@NotNull Player player) {
        // Mark the boundary before recovery can send a position correction. A role change
        // during recovery publishes the updated role through SpectatorManager.
        if (telemetryEnabled())
            TestTelemetryPublisher.publish(
                    plugin, slot(), player, telemetryRound(), "HELD_INTERMISSION", null);
        if (retainsParticipantSpectatorsForNextRound()) recovery.holdForNextRound(player);
        else recovery.waitAtArena(player);
    }

    /** A dedicated viewpoint is optional; every playable map already defines a spectator spawn. */
    protected Location resolveIntroductionSpawnPoint() {
        Location configured = gameConfig.getIntroductionSpawnPoint();
        if (configured == null) configured = getSpectatorSpawnLocation();
        if (configured == null) configured = gameConfig.getSpectatorSpawnPoint();
        if (configured == null || configured.getWorld() != null) return configured;

        // Map configuration can be parsed before its physical world is loaded (LaserBox and
        // other managers intentionally do this during startup). Bind the raw coordinates at the
        // last possible point before chunk preloading or teleportation so Bukkit never receives a
        // Location whose target world is null.
        World world = Bukkit.getWorld(getWorldName());
        if (world == null) return null;
        Location rebound = configured.clone();
        rebound.setWorld(world);
        return rebound;
    }

    /** A lesson with its own spawn and controls can take ownership of the entire restore. */
    protected boolean restoreIntroductionParticipant(Player player) {
        return false;
    }

    protected void afterPreGameRestore(Player player) {}

    /** Lets an arena keep competitors at assigned locations during rule introduction. */
    protected Location resolveParticipantIntroductionSpawn(@NotNull Player player) {
        return resolveIntroductionSpawnPoint();
    }

    protected void teleportIntroductionParticipants(@NotNull Location spawn) {
        teleportAllPlayers(spawn);
    }

    protected GameMode participantIntroductionMode() {
        return isInteractiveIntroduction()
                ? GameMode.ADVENTURE
                : gameConfig.getIntroductionGameMode();
    }

    public final boolean requiresIntroductionSpectator() {
        return isIntroductionPhase()
                && !isInteractiveIntroduction()
                && SpectatorStateService.isSpectatorMode(participantIntroductionMode());
    }

    protected void broadcastRuleSection(@NotNull List<String> lines) {
        for (String line : lines) audience().message(LegacyText.translateColorCodes(line));
        audience().arenaSound(Sound.BLOCK_NOTE_BLOCK_PLING, .26f, 1F);
    }

    /** One durable chat line at preparation; skips title when countdown follows immediately. */
    protected void announceGamePreparation(String message) {
        announceGamePreparation(message, null, null);
    }

    /**
     * One durable chat line plus optional title for arenas with an independent preparation window.
     */
    protected void announceGamePreparation(String message, String title, String subtitle) {
        audience().message(message);
        if (title != null && !title.isBlank()) audience().title(title, subtitle);
        logGame(
                Level.INFO,
                MessageConfig.logText("logs.games.common.session.flow-tag"),
                MessageConfig.logText("logs.games.common.session.preparation"));
    }

    protected void showPreparationCountdown(int seconds) {
        run.preparation.showCountdown(seconds);
    }

    /** Runs the default five-second final countdown. */
    protected void startFinalCountdown(
            String gameTitle, String startTitle, String startSubtitle, @NotNull Runnable onStart) {
        startFinalCountdown(5, gameTitle, startTitle, startSubtitle, onStart);
    }

    /**
     * Runs the authoritative final countdown. The supplied callback starts live game systems at T0;
     * the stage transition, start title and high cue all happen in that same server tick.
     */
    protected void startFinalCountdown(
            int countdownSeconds,
            String gameTitle,
            String startTitle,
            String startSubtitle,
            @NotNull Runnable onStart) {
        run.preparation.countdown(
                countdownSeconds,
                gameTitle,
                new GamePreparation.Start(startTitle, startSubtitle),
                onStart);
    }

    /** A selection window stays in COUNTDOWN and has no start cues. */
    protected final void startSelectionCountdown(
            int seconds, String gameTitle, Runnable onComplete) {
        run.preparation.countdown(seconds, gameTitle, null, onComplete);
    }

    /** Translate countdown blocks by the active paired venue offset. */
    protected Vector[] getCountdownBlockDisappearanceBounds() {
        if (!gameConfig.hasCountdownBlockDisappearance()) return null;
        var first = gameConfig.getCountdownBlockDisappearancePos1().clone();
        var second = gameConfig.getCountdownBlockDisappearancePos2().clone();
        var session = slot().activeSession();
        if (session != null && session.venue() instanceof PairedCopyVenue pair) {
            first.add(pair.offset());
            second.add(pair.offset());
        }
        return new Vector[] {first, second};
    }

    /**
     * True when multiple concurrent instances of the same map overlap on identical physical
     * coordinates (e.g., AceRace/ParkourWarrior daily slots) and must never mutate shared blocks.
     */
    protected boolean sharesOverlappingTrackCoordinates() {
        return false;
    }

    /**
     * A live remaining-time clock with an exact endpoint: duration is rendered at T0, the first
     * decrement occurs at T0+20 ticks, and zero/onEnd occur at T0+duration*20 ticks.
     */
    protected final RoundClock roundClock() {
        return run.clock;
    }

    protected final RoundTasks roundTasks() {
        return run.tasks;
    }

    public void cancelFinalCountdown() {
        run.preparation.cancelCountdown();
        if (countdownBlockDisappearance != null) countdownBlockDisappearance.cancel();
    }

    protected String getFinalCountdownSubtitle(String gameTitle) {
        String name =
                gameTypeEnum != null && gameTypeEnum.toString() != null
                        ? gameTypeEnum.toString()
                        : gameTitle;
        return GameMessages.GAME_START_COUNT_DOWN_SUBTITLE.replace("%game%", name);
    }

    protected String getFinalCountdownTitle(int seconds) {
        return GameMessages.GAME_START_COUNT_DOWN_TITLE.replace("%time%", String.valueOf(seconds));
    }

    protected String getFinalCountdownSubtitle(String gameTitle, int seconds) {
        return getFinalCountdownSubtitle(gameTitle);
    }

    protected void announceGameStart(String title, String subtitle) {
        audience().title(title, subtitle);
        logGame(
                Level.INFO,
                MessageConfig.logText("logs.games.common.session.flow-tag"),
                MessageConfig.logText("logs.games.common.session.started"));
    }

    protected void announceGameEnd(String title, String subtitle) {
        timerBar.clear();
        if (!isSettlementAllowed()) {
            logGame(
                    Level.INFO,
                    MessageConfig.logText("logs.games.common.session.flow-tag"),
                    MessageConfig.logText("logs.games.common.session.voided"));
            return;
        }
        boolean hasNextRound =
                isFormalEventRun()
                        && plugin.getScheduleManager() != null
                        && plugin.getScheduleManager().hasNextRound(gameTypeEnum);
        String completionTitle =
                hasNextRound
                        ? GameMessages.GAME_ROUND_COMPLETE_TITLE
                        : GameMessages.GAME_ROUND_END_TITLE;
        String roundCompleteSub =
                GameMessages.GAME_ROUND_COMPLETE_SUBTITLE != null
                                && !GameMessages.GAME_ROUND_COMPLETE_SUBTITLE.isBlank()
                        ? GameMessages.GAME_ROUND_COMPLETE_SUBTITLE
                        : "<muted>Round Complete";
        String gameOverSub =
                GameMessages.GAME_ROUND_END_SUBTITLE != null
                                && !GameMessages.GAME_ROUND_END_SUBTITLE.isBlank()
                        ? GameMessages.GAME_ROUND_END_SUBTITLE
                        : "<muted>Game Over";
        String defaultSubtitle = hasNextRound ? roundCompleteSub : gameOverSub;
        String trimmedSub = subtitle == null ? "" : subtitle.trim();
        String plainSub = LegacyText.plainText(trimmedSub);
        boolean genericSubtitle =
                trimmedSub.isBlank()
                        || "Game Over".equalsIgnoreCase(plainSub)
                        || "Round Complete".equalsIgnoreCase(plainSub)
                        || trimmedSub.equals(roundCompleteSub)
                        || trimmedSub.equals(gameOverSub);
        String completionSubtitle = genericSubtitle ? defaultSubtitle : trimmedSub;
        audience().title(completionTitle, completionSubtitle);
        logGame(
                Level.INFO,
                MessageConfig.logText("logs.games.common.session.flow-tag"),
                MessageConfig.logText("logs.games.common.session.settlement-started"));
    }

    /**
     * The main thread never blocks on WAL or SQL. A rejected WAL cannot produce a normal result.
     */
    protected final void settleLocalGame(@Nullable Event result, Runnable publishResult) {
        run.settlement.submit(result, publishResult);
    }

    protected final void finishRemoteGame(Event result) {
        run.settlement.remote(result);
    }

    protected final boolean isSettlementAllowed() {
        return run.stop == GameRun.Stop.NORMAL || run.stop == GameRun.Stop.EMERGENCY;
    }

    public void cancelIntroduction() {
        run.preparation.cancelIntroduction();
    }

    /**
     * Whether an interactive introduction lets this participant use the world (break, interact,
     * pick up and drop) under the game's own rules. Damage protection is never lifted.
     */
    public boolean allowsIntroductionWorldInteraction(@NotNull Player player) {
        return false;
    }

    /** Optional game-owned activity; the shared introduction still owns timing and recovery. */
    protected void onIntroductionStarted() {}

    /** Called once for completion, cancellation, reset or disposal, before normal preparation. */
    protected void onIntroductionStopped() {}

    /**
     * Where a player (re)joining or being pulled back during PREPARATION should land: the
     * introduction spawn point while the introduction phase runs, otherwise the given
     * normal-preparation fallback.
     */
    public Location getPreparationTeleportLocation(@NotNull Location fallback) {
        Location introductionSpawnPoint = resolveIntroductionSpawnPoint();
        if (isIntroductionPhase() && introductionSpawnPoint != null) return introductionSpawnPoint;
        return fallback;
    }

    public boolean isSpectator(@NotNull Player player) {
        return plugin.getGameManager().getPlayerSpectatorStatus(player.getUniqueId()) == this;
    }

    /** Returns whether this runtime instance has been released and may no longer own players. */
    public final boolean isDisposed() {
        return disposed;
    }

    /**
     * Gameplay admission is separate from roster membership, which still owns results and recovery.
     */
    public final boolean isGameplayParticipant(@NotNull Player player) {
        return !disposed
                && !notAreaPlayer(player)
                && !plugin.getGameManager()
                        .getSpectatorManager()
                        .isExcludedFromGameplay(player.getUniqueId());
    }

    public final boolean isGameplayParticipant(@NotNull UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        return player != null && isGameplayParticipant(player);
    }

    /** Recovery callbacks may restore an eliminated participant, but only in their original run. */
    public final long captureGameGeneration() {
        return startGeneration;
    }

    /** Recovery may restore an eliminated roster member while the same run still owns them. */
    public final BukkitTask scheduleParticipantRecovery(
            Player player, Runnable action, long ticks) {
        return participantCallbacks().schedule(player, action, ticks, false);
    }

    /** Respawn can synchronously invoke listeners, so validate ownership again before recovery. */
    public final BukkitTask scheduleParticipantRespawn(Player player, Runnable afterRespawn) {
        return recoveryMechanic().respawn(player, 1L, afterRespawn);
    }

    /** Delayed gameplay also rechecks the shared spectator admission rule before changing state. */
    public final BukkitTask scheduleGameplayAction(Player player, Runnable action, long ticks) {
        return participantCallbacks().schedule(player, action, ticks, true);
    }

    private ParticipantCallbacks participantCallbacks() {
        if (participantCallbacks == null)
            participantCallbacks = new ParticipantCallbacks(this, plugin, scheduler);
        return participantCallbacks;
    }

    protected final void invalidateParticipantCallbacks() {
        if (graph != null) graph.reset();
        run.cancelPhase();
        cancelParticipantCallbacks();
        startGeneration++;
        if (preload != null) preload.close();
    }

    final void cancelParticipantCallbacks() {
        if (participantCallbacks != null) participantCallbacks.cancel();
    }

    public final boolean isCurrentParticipantConnection(long generation, Player player) {
        return generation == startGeneration
                && !disposed
                && plugin.isLoaded()
                && getGameStageEnum() != GameStageEnum.WAITING
                && getGameStageEnum() != GameStageEnum.END
                && Bukkit.getPlayer(player.getUniqueId()) == player
                && !notAreaPlayer(player)
                && plugin.getGameManager().getBasePlayerArea(player.getUniqueId()) == this;
    }

    /** Unified spectator identity for both arena spectators and eliminated participants. */
    public boolean isManagedSpectator(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        return plugin.getGameManager().getSpectatorManager().isGameSpectator(uuid)
                && plugin.getGameManager().getSpectatorManager().areaOf(uuid) == this;
    }

    public void handleSpectatorJoin(@NotNull Player player) {
        if (isSpectator(player)) {
            teleportSpectatorAsync(
                    player,
                    plugin.getGameManager()
                            .getSpectatorManager()
                            .defaultDestination(player, slot()));
        }
    }

    public void teleportAllSpectators(@NotNull Location location) {
        for (Player player : getOnlineSpectators()) {
            teleportSpectatorAsync(player, location);
        }
    }

    public void addSpectator(@NotNull Player player) {
        addSpectator(
                player,
                plugin.getGameManager().getSpectatorManager().defaultDestination(player, slot()));
    }

    /**
     * Adds a spectator and sends them directly to an explicitly selected location in this instance.
     */
    public void addSpectator(@NotNull Player player, @NotNull Location location) {
        teleportSpectatorAsync(player, location);
    }

    public Set<UUID> getSpectatorUniqueIds() {
        return plugin.getGameManager().getSpectatorManager().routes().viewers(slot());
    }

    /**
     * Loads the destination chunk without blocking the server thread, then applies spectator state.
     */
    public void teleportSpectatorAsync(@NotNull Player player, @NotNull Location location) {
        plugin.getGameManager()
                .getSpectatorManager()
                .teleportManaged(
                        player,
                        slot(),
                        location,
                        success -> {
                            if (success) return;
                            plugin.getGameManager().leaveSpectating(player);
                            logGame(
                                    Level.WARNING,
                                    MessageConfig.logText("logs.games.common.spectator.tag"),
                                    MessageConfig.logText(
                                            "logs.games.common.spectator.teleport-failed",
                                            player.getName()));
                        });
    }

    /**
     * Applies the common spectator presentation; area subclasses may add game-specific overlays.
     */
    protected void applySpectatorGameMode(@NotNull Player player) {
        // Optional game overlay only. SpectatorManager owns identity, mode and passive protection.
    }

    /** Additional read-only tools installed by the active game overlay. */
    public Set<Integer> spectatorToolSlots() {
        var session = slot().activeSession();
        return session == null ? Set.of() : session.spectatorToolSlots();
    }

    public boolean handleSpectatorTool(Player player, SpectatorControlAction action) {
        var session = slot().activeSession();
        return session != null && session.handleSpectatorTool(player, action);
    }

    public final void applyManagedSpectatorPresentation(@NotNull Player player) {
        applySpectatorGameMode(player);
    }

    /** Restores any per-game spectator state before the player leaves this game. */
    protected void clearSpectatorGameMode(@NotNull Player player) {
        // Optional game overlay cleanup only.
    }

    /**
     * Whether spectators of this area survive a disconnect and are restored on reconnect
     * (teleported back to the spectator spawn by {@link #handleSpectatorJoin}). Default {@code
     * false}: a spectator who quits is dropped, because {@code GameManagerHandler.onPlayerQuit}
     * calls {@code leaveSpectating}. Areas that opt in must release their spectators on game end
     * via {@link #releaseAllSpectators()}, otherwise a reconnecting spectator would land in a
     * finished game.
     */
    public boolean keepSpectatorAcrossReconnect() {
        return false;
    }

    /** Release external viewers only while this instance still owns them. */
    public void releaseAllSpectators() {
        for (UUID id : getSpectatorUniqueIds()) removeSpectator(id);
    }

    /**
     * Detaches a spectator for a transfer to another live game without an intermediate lobby
     * teleport.
     */
    public void detachSpectator(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        if (!isSpectator(player)) return;
        timerBar.remove(player);
        clearSpectatorGameMode(player);
        player.setLevel(0);
    }

    /** Withdraw just this slot. Restore completion belongs to the old admission. */
    public final CompletableFuture<Boolean> withdrawBeforeStart() {
        GameRun current = run;
        if (current.stop != GameRun.Stop.NORMAL || current.hasStarted())
            return CompletableFuture.completedFuture(false);
        current.stop = GameRun.Stop.WITHDRAW;
        try {
            if (preload != null) preload.withdraw();
            current.finish(RunResult.WITHDRAWN);
            if (!ownsRun(current)) return current.restoration();
            return abortAndReset().whenComplete(current::restored);
        } catch (RuntimeException failure) {
            current.finish(RunResult.FAILED);
            current.restored(false, failure);
            throw failure;
        }
    }

    public void endGameFinally() {
        GameRun current = run;
        if (current.stop == GameRun.Stop.NORMAL) current.stop = GameRun.Stop.EMERGENCY;
        if (current.stop != GameRun.Stop.WITHDRAW) current.finish(RunResult.ABORTED);
        if (!ownsRun(current)) return;
        if (current.settlement.releasing()) {
            current.retryRelease();
            return;
        }
        current.beginRestoreRetry();
        if (getGameStageEnum() == GameStageEnum.END) {
            current.settlement.discard();
            return;
        }

        try {
            cancelIntroduction();
            cancelFinalCountdown();
            timerBar.clear();
            endGame();
        } catch (RuntimeException failure) {
            try {
                current.settlement.discard();
            } catch (RuntimeException cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        // A started game can still be waiting for the journal. A partial start can ignore endGame.
        if (!current.settlement.pending()) current.settlement.discard();
    }

    /**
     * Cancels a partial run and restores its arena without awarding points or publishing completion
     * events. The returned future completes only after an asynchronous template/world restore has
     * finished and the instance is ready again.
     */
    public CompletableFuture<Boolean> abortAndReset() {
        if (isRemoteExecution())
            return disposed
                    ? CompletableFuture.completedFuture(false)
                    : remoteDriver().requestStop("abort-and-reset", false).toCompletableFuture();
        GameRun current = run;
        if (!Bukkit.isPrimaryThread())
            return mapLifecycle.runOnMain(
                    () -> ownsRun(current) ? abortAndReset() : current.restoration());
        if (disposed) return CompletableFuture.completedFuture(false);
        if (current.settlement.releasing()) return current.retryRelease();
        var active = activeMapOperation();
        if (!active.isDone()) return active.copy();
        if (getGameStageEnum() == GameStageEnum.WAITING)
            return CompletableFuture.completedFuture(true);

        if (current.stop != GameRun.Stop.WITHDRAW) current.stop = GameRun.Stop.ABORT;
        try {
            endGameFinally();
            return current.restoration();
        } catch (RuntimeException failure) {
            if (ownsRun(current)) current.restored(false, failure);
            throw failure;
        }
    }

    public final void releaseCountdownViewer(Player player) {
        if (countdownBlockDisappearance != null) countdownBlockDisappearance.releaseViewer(player);
    }

    public void removeSpectator(@NotNull UUID uuid) {
        if (plugin.getGameManager().getPlayerSpectatorStatus(uuid) != this) return;
        var player = Bukkit.getPlayer(uuid);
        if (player != null) removeSpectator(player);
        else plugin.getGameManager().getSpectatorManager().routes().clear(uuid, slot());
    }

    public void removeSpectator(@NotNull Player player) {
        if (!isSpectator(player)) return;
        releaseCountdownViewer(player);
        timerBar.remove(player);
        recovery().teleportToLobby(player);
        clearSpectatorGameMode(player);
        plugin.getGameManager().getSpectatorManager().routes().clear(player.getUniqueId(), slot());
        player.setLevel(0);
    }

    public List<Player> getOnlineSpectators() {
        List<Player> list = new ArrayList<>();
        for (UUID uuid : getSpectatorUniqueIds()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                list.add(player);
            }
        }

        return list;
    }

    public List<ChampionshipPlayer> getOnlineCCSpectators() {
        List<ChampionshipPlayer> list = new ArrayList<>();
        for (UUID uuid : getSpectatorUniqueIds()) {
            ChampionshipPlayer championshipPlayer = plugin.getPlayerManager().getPlayer(uuid);
            if (championshipPlayer != null) {
                list.add(championshipPlayer);
            }
        }

        return list;
    }

    public void cleanDroppedItems() {
        Vector pos1 = getGameConfig().getAreaPos1();
        Vector pos2 = getGameConfig().getAreaPos2();
        Location spectatorSpawn = getSpectatorSpawnLocation();
        World world = Bukkit.getWorld(getWorldName());
        if (world == null && spectatorSpawn != null) world = spectatorSpawn.getWorld();
        if (world != null && pos1 != null && pos2 != null) {
            world.getNearbyEntities(
                            new BoundingBox(
                                    pos1.getX(),
                                    pos1.getY(),
                                    pos1.getZ(),
                                    pos2.getX(),
                                    pos2.getY(),
                                    pos2.getZ()))
                    .forEach(
                            entity -> {
                                if (entity instanceof Item) {
                                    entity.remove();
                                }
                            });
        }
    }

    public boolean notInArea(Location location) {
        if (location == null) return true;
        Vector pos1 = getGameConfig().getAreaPos1();
        Vector pos2 = getGameConfig().getAreaPos2();
        Location spectatorSpawn = getSpectatorSpawnLocation();
        World areaWorld = Bukkit.getWorld(getWorldName());
        if (areaWorld == null && spectatorSpawn != null) areaWorld = spectatorSpawn.getWorld();
        return location.getWorld() == null
                || areaWorld == null
                || pos1 == null
                || pos2 == null
                || !location.getWorld().getName().equals(areaWorld.getName())
                || !triggers().inside(location, pos1, pos2);
    }

    /**
     * The space an external spectator may explore. Usually this is the instance boundary, while a
     * shared map can override it to include all of its permanently allocated instance copies.
     */
    public boolean isSpectatorLocationAllowed(@NotNull Location location) {
        return !notInArea(location);
    }

    public abstract Location getSpectatorSpawnLocation();

    /**
     * Location used by the admin world-teleport command when this instance owns the target world.
     * Replicated games can override this to expose their copy-0 anchor without changing the normal
     * spectator routing behavior.
     */
    public Location getAdminTeleportLocation() {
        Location configured = getGameConfig().getGameSpawnPoint();
        return configured != null ? configured : getSpectatorSpawnLocation();
    }

    /** Copy ordering used when a physical world contains several replicated instances. */
    public int getCopyIndex() {
        return 0;
    }

    public int getTimer() {
        return run.clock.remaining();
    }

    public abstract void endGame();

    public abstract void resetArea();

    public abstract C getGameConfig();

    public String getWorldName() {
        return gameConfig.runtimeWorldName();
    }

    public World getWorld() {
        return Bukkit.getWorld(getWorldName());
    }

    /** Stable snapshot of every participant assigned to the current run. */
    public abstract Collection<UUID> getParticipantUniqueIds();

    /**
     * Local arenas prepare their world first. The introduction owns the hand-off to the countdown.
     */
    public final void startGamePreparation() {
        long generation = captureGameGeneration();
        transitionTo(GameStageEnum.PREPARATION);
        prepareArena();
        if (!disposed
                && generation == captureGameGeneration()
                && getGameStageEnum() == GameStageEnum.PREPARATION)
            startGameIntroduction(this::startFormalPreparation);
    }

    /** Optional setup before rules are presented, e.g. enclosing lanes or snapshotting terrain. */
    protected void prepareArena() {}

    protected abstract void startFormalPreparation();

    private java.util.Map<UUID, IntroductionArrival> introductionArrivals;

    private record IntroductionArrival(Player connection, World world) {}

    final void placeIntroduction(Location spawn, java.util.function.BooleanSupplier current) {
        var previous = introductionArrivals;
        introductionArrivals = new java.util.HashMap<>();
        try {
            teleportIntroductionParticipants(spawn);
            if (current.getAsBoolean()) recovery().introduce();
        } finally {
            introductionArrivals = previous;
        }
    }

    final boolean arrivedForIntroduction(Player player) {
        if (introductionArrivals == null) return true;
        // A custom lesson may own placement and supply an individual spawn.
        var arrival = introductionArrivals.get(player.getUniqueId());
        if (arrival != null)
            return arrival.connection() == player
                    && arrival.world() != null
                    && player.getWorld() == arrival.world();
        Location spawn = resolveParticipantIntroductionSpawn(player);
        return spawn != null && spawn.getWorld() != null && player.getWorld() == spawn.getWorld();
    }

    public void teleportAllPlayers(Location location) {
        int index = 0;
        for (UUID id : getParticipantUniqueIds()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                var destination =
                        TeleportPositions.getCollisionSafeTeleportLocation(location, index);
                var arrivals = introductionArrivals;
                boolean moved = ParticipantRecovery.arrive(player, destination);
                if (arrivals != null)
                    arrivals.put(
                            id,
                            new IntroductionArrival(player, moved ? destination.getWorld() : null));
            }
            index++;
        }
    }

    public abstract boolean notAreaPlayer(@NotNull Player player);

    public abstract void handlePlayerDeath(@NotNull PlayerDeathEvent event);

    public abstract void handlePlayerQuit(@NotNull PlayerQuitEvent event);

    public abstract void handlePlayerJoin(@NotNull Player player);

    private GameMapLifecycle localMap() {
        if (mapLifecycle == null)
            throw new IllegalStateException("Remote matches have no local world");
        return mapLifecycle;
    }
}
