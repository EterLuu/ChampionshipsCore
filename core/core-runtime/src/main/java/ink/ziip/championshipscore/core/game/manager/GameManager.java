package ink.ziip.championshipscore.core.game.manager;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.ChampionshipPermissions;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.MainCommand;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.bingo.BingoArenaProvider;
import ink.ziip.championshipscore.core.game.instance.GameRun;
import ink.ziip.championshipscore.core.game.presence.ActorPresence;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.spectate.SpectateMenu;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.core.game.world.LocalWorldExecutionGateway;
import ink.ziip.championshipscore.core.game.world.WorldExecutionRouter;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameRegistry;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

public class GameManager extends BaseManager {
    public enum GameStopResult {
        SETTLEMENT_STARTED,
        PRE_START_ABORTED,
        NOT_ACTIVE,
        NOT_REGISTERED,
        FAILED
    }

    public record ReloadReport(
            int reusedInstances,
            int resetInstances,
            int failedResets,
            int reloadedConfigurations,
            int failedConfigurations,
            int enabledManagers,
            int disabledManagers,
            int remoteMatchesStopped) {}

    private final GameAdmission admission = new GameAdmission(this);

    public GameAdmission admission() {
        return admission;
    }

    RuntimePlugin core() {
        return plugin;
    }

    final ParticipantRegistry participants = new ParticipantRegistry();
    private final RemoteWorldSlots remoteWorlds = new RemoteWorldSlots(plugin, this);

    public RemoteWorldSlots remoteWorlds() {
        return remoteWorlds;
    }

    private final GameHotReload hotReload = new GameHotReload(new ReloadHost());
    @Getter private final ScopedEventRouter eventRouter;
    private final GameManagerHandler gameManagerHandler;
    private final SpectateMenu spectateMenu;
    @Getter private final SpectatorManager spectatorManager;
    @Getter private final WorldExecutionRouter worldExecutionRouter;
    private final Map<GameTypeEnum, ArenaSlotManager<?, ?>> areaManagers;

    public BingoArenaProvider bingo() {
        return (BingoArenaProvider) areaManagers.get(GameTypeEnum.Bingo);
    }

    public <M extends ArenaSlotManager<?, ?>> M manager(GameRegistry.Key<M> module) {
        return module.type().cast(areaManagers.get(module.game()));
    }

    /** Lazily parsed from {@link CCConfig#ENABLED_GAMES}; see {@link #getEnabledGames()}. */
    private Set<GameTypeEnum> enabledGames;

    /**
     * Managers that have actually been loaded, including disabled games opened through map editing.
     */
    private final Set<GameTypeEnum> loadedGameManagers = EnumSet.noneOf(GameTypeEnum.class);

    public GameManager(
            RuntimePlugin championshipsCore,
            GameRegistry<RuntimePlugin, ArenaSlotManager<?, ?>> registry) {
        super(championshipsCore);
        eventRouter = new ScopedEventRouter(plugin, presence());
        gameManagerHandler = new GameManagerHandler(championshipsCore);
        spectateMenu = new SpectateMenu(championshipsCore, this);
        spectatorManager = new SpectatorManager(championshipsCore, this);
        var managers = new EnumMap<GameTypeEnum, ArenaSlotManager<?, ?>>(GameTypeEnum.class);
        managers.putAll(registry.createAll(plugin));
        for (var game : GameTypeEnum.values())
            Objects.requireNonNull(managers.get(game), game::name);
        if (!(managers.get(GameTypeEnum.Bingo) instanceof BingoArenaProvider))
            throw new IllegalStateException("Bingo registration must provide BingoArenaProvider");
        areaManagers = Collections.unmodifiableMap(managers);
        worldExecutionRouter =
                new WorldExecutionRouter(
                        new LocalWorldExecutionGateway(
                                admission::localWorldReady, admission::startLocalWorld));
    }

    @Nullable
    public ArenaSlotManager<?, ?> getAreaManager(GameTypeEnum gameTypeEnum) {
        return areaManagers.get(gameTypeEnum);
    }

    public boolean isGameManagerLoaded(@NotNull GameTypeEnum gameTypeEnum) {
        return loadedGameManagers.contains(gameTypeEnum);
    }

    /** Returns a bound map's admin teleport anchor, or {@code null} when the world is unbound. */
    @Nullable
    public Location getMapTeleportLocation(@NotNull String worldName) {
        for (GameTypeEnum gameType : GameTypeEnum.values()) {
            ArenaSlotManager<?, ?> manager = areaManagers.get(gameType);
            if (manager == null) continue;
            Location target = manager.getWorldTeleportLocation(worldName);
            if (target != null) return target;
        }
        return null;
    }

    /**
     * Loads an otherwise disabled game's manager for map preparation. The operation is idempotent
     * so reopening its map UI cannot register worlds, listeners, or runtime instances twice.
     *
     * @return true when a load was started; false when the manager was already available or absent.
     */
    public boolean loadGameForEditing(@NotNull GameTypeEnum gameTypeEnum) {
        if (!loadGameManager(gameTypeEnum)) return false;
        plugin.getLogger()
                .info(
                        LogText.formatModuleLog(
                                "GameManager",
                                MessageConfig.logText("logs.games.common.registration.load-tag"),
                                MessageConfig.logText(
                                        "logs.games.common.registration.editor-loaded",
                                        gameTypeEnum)));
        return true;
    }

    private boolean loadGameManager(@NotNull GameTypeEnum gameTypeEnum) {
        ArenaSlotManager<?, ?> manager = areaManagers.get(gameTypeEnum);
        if (manager == null || !loadedGameManagers.add(gameTypeEnum)) return false;
        try {
            manager.load();
        } catch (RuntimeException | Error failure) {
            try {
                manager.unload();
                loadedGameManagers.remove(gameTypeEnum);
            } catch (RuntimeException | Error cleanupFailure) {
                // Keep ownership visible if partial registration could not be cleaned up.
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
        return true;
    }

    /**
     * @return true if {@code gameTypeEnum} is listed in the {@code enabled-games} config option.
     *     Only enabled games load their area worlds and can be started or operated.
     */
    public boolean isGameEnabled(@NotNull GameTypeEnum gameTypeEnum) {
        return getEnabledGames().contains(gameTypeEnum);
    }

    /**
     * @return the games enabled via the {@code enabled-games} config option. Parsed lazily on first
     *     use (the configuration file is loaded after this manager is constructed),
     *     case-insensitively; unknown names are logged once and ignored. An empty list means no
     *     game is enabled.
     */
    public Set<GameTypeEnum> getEnabledGames() {
        if (enabledGames == null) {
            Set<GameTypeEnum> parsed = EnumSet.noneOf(GameTypeEnum.class);
            List<String> configured =
                    plugin.getConfigurationManager()
                            .getCCConfig()
                            .snapshot()
                            .gameplay()
                            .enabledGames();
            if (configured != null) {
                for (String name : configured) {
                    if (name == null) continue;
                    String trimmed = name.trim();
                    GameTypeEnum type = GameTypeEnum.fromCommand(trimmed);
                    if (type != null) parsed.add(type);
                    else {
                        plugin.getLogger()
                                .log(
                                        Level.WARNING,
                                        LogText.formatModuleLog(
                                                "GameManager",
                                                MessageConfig.logText(
                                                        "logs.games.common.registration.config-tag"),
                                                MessageConfig.logText(
                                                        "logs.games.common.registration.unknown-game",
                                                        trimmed)));
                    }
                }
            }
            enabledGames = parsed;
        }
        return enabledGames;
    }

    /** Immutable snapshot taken before ConfigurationManager replaces the global config values. */
    public Set<GameTypeEnum> enabledGamesSnapshot() {
        return Set.copyOf(getEnabledGames());
    }

    /**
     * Reconciles global game enablement without tearing down unchanged maps. Idle instances retain
     * their worlds, listeners and loaded templates; only non-WAITING instances are force-reset.
     * Managers are loaded/unloaded solely when enabled-games actually changes.
     */
    public CompletionStage<ReloadReport> hotReload(@NotNull Set<GameTypeEnum> previouslyEnabled) {
        if (!Bukkit.isPrimaryThread())
            throw new IllegalStateException("GameManager hot reload must run on the server thread");

        enabledGames = null;
        return hotReload.reload(previouslyEnabled, Set.copyOf(getEnabledGames()));
    }

    /** Adapts the existing registries and arena lifecycle without storing a second registry. */
    private final class ReloadHost implements GameHotReload.Host {
        public Set<GameTypeEnum> loadedGames() {
            return Set.copyOf(loadedGameManagers);
        }

        public List<? extends GameHotReload.Area> instances(GameTypeEnum type) {
            var manager = areaManagers.get(type);
            if (manager == null) return List.of();
            return manager.getRuntimeInstances().stream().map(ReloadArea::new).toList();
        }

        public int activeRemoteMatches() {
            return (int)
                    remoteWorlds.snapshot().stream()
                            .filter(
                                    instance ->
                                            instance.getGameStageEnum() != GameStageEnum.WAITING)
                            .count();
        }

        public CompletionStage<Void> stopRemoteMatches() {
            return plugin.getRemoteWorldManager().abortForReload();
        }

        public boolean disable(GameTypeEnum type) {
            if (!loadedGameManagers.contains(type)) return false;
            var manager = areaManagers.get(type);
            if (manager != null) manager.unload();
            loadedGameManagers.remove(type);
            return true;
        }

        public boolean enable(GameTypeEnum type) {
            return loadGameManager(type);
        }

        public void execute(Runnable action) {
            if (!plugin.isEnabled())
                throw new IllegalStateException("plugin disabled during game reload");
            if (Bukkit.isPrimaryThread()) action.run();
            else Bukkit.getScheduler().runTask(plugin, action);
        }
    }

    private final class ReloadArea implements GameHotReload.Area {
        private final ArenaSlot<?> instance;

        ReloadArea(ArenaSlot<?> instance) {
            this.instance = instance;
        }

        public Object configuration() {
            return instance.getGameConfig();
        }

        public boolean active() {
            return instance.getGameStageEnum() != GameStageEnum.WAITING
                    || instance.hasPendingPreparation();
        }

        public boolean reloadConfiguration() {
            return instance.getGameConfig().reloadConfigurationChecked(plugin.getFolder());
        }

        public CompletionStage<Boolean> reset() {
            if (plugin.getDailyManager() != null) plugin.getDailyManager().abort(instance);
            return instance.abortAndReset();
        }
    }

    /** Called after identity admission, or when restoring online players at bootstrap. */
    public void initializeOnlinePlayer(@NotNull Player player) {
        gameManagerHandler.initializeOnlinePlayer(player);
    }

    private CompletableFuture<Void> initialMaps;

    public CompletionStage<Void> whenInitialMapsLoaded() {
        return initialMaps.minimalCompletionStage();
    }

    @Override
    public void load() {
        long started = System.nanoTime();
        hotReload.open();
        var enabled = getEnabledGames();
        for (var type : enabled) loadGameManager(type);

        initialMaps = awaitInitialMaps(enabled, started);
        gameManagerHandler.register();
        spectateMenu.start();
        spectatorManager.load();
    }

    private CompletableFuture<Void> awaitInitialMaps(Set<GameTypeEnum> enabled, long started) {
        // Count definitions once (including remote and pending maps), but await every replica.
        var operations = new ArrayList<CompletableFuture<Boolean>>();
        int ready = 0;
        int pending = 0;
        for (var type : enabled) {
            var manager = areaManagers.get(type);
            for (var name : manager.getAreaNameList()) {
                var config = manager.getMapConfig(name);
                if (config != null && config.isPrepareReady()) ready++;
                else pending++;
            }
            for (var instance : manager.getRuntimeInstances())
                operations.add(instance.mapOperationSnapshot());
        }
        var summary =
                new StartupSummary(
                        enabled.size(),
                        areaManagers.size() - enabled.size(),
                        ready,
                        pending,
                        CCConfig.lazyArenaLoading(plugin) ? "LAZY" : "EAGER");
        var worlds = plugin.getWorldManager();
        return CompletableFuture.allOf(operations.toArray(CompletableFuture[]::new))
                .thenRun(
                        () ->
                                plugin.getLogger()
                                        .info(
                                                summary.format(
                                                        worlds.loadedArenaCount(),
                                                        TimeUnit.NANOSECONDS.toMillis(
                                                                System.nanoTime() - started))));
    }

    private record StartupSummary(int enabled, int disabled, int ready, int pending, String mode) {
        String format(int worlds, long elapsedMillis) {
            return LogText.formatModuleLog(
                    "GameManager",
                    MessageConfig.logText("logs.games.common.registration.load-tag"),
                    MessageConfig.logText(
                            "logs.games.common.registration.startup-summary",
                            enabled,
                            disabled,
                            ready,
                            pending,
                            mode,
                            worlds,
                            elapsedMillis));
        }
    }

    @Override
    public void unload() {
        if (initialMaps != null) initialMaps.cancel(false);
        hotReload.close();
        spectateMenu.stop();
        spectatorManager.unload();
        for (GameTypeEnum gameType : EnumSet.copyOf(loadedGameManagers)) {
            ArenaSlotManager<?, ?> manager = areaManagers.get(gameType);
            if (manager != null) manager.unload();
        }
        loadedGameManagers.clear();
        enabledGames = null;
        remoteWorlds.close();
        participants.clear();

        gameManagerHandler.unRegister();
        eventRouter.close();
    }

    /** Freeze formal ownership before releasing schedules, callbacks or players. */
    public FormalArenas formalArenas(GameTypeEnum game) {
        var runs = new ArrayList<GameRun>();
        var manager = areaManagers.get(game);
        if (manager != null)
            for (var area : manager.getRuntimeInstances()) runs.add(area.currentRun());
        for (var remote : remoteWorlds.snapshot())
            if (remote.getGameTypeEnum() == game) runs.add(remote.currentRun());
        return new FormalArenas(plugin, game, runs);
    }

    public CompletionStage<Void> abortEventRuns(GameTypeEnum game, Collection<GameRun> admitted) {
        return new FormalArenas(plugin, game, admitted).abort();
    }

    public boolean hasActiveEventAreas(@NotNull GameTypeEnum gameTypeEnum) {
        return !formalArenas(gameTypeEnum).isEmpty();
    }

    /**
     * Every exact runtime target which an administrator can stop. This deliberately includes
     * pre-start stages so a stuck preload/countdown can be reset without touching sibling copies.
     */
    public @NotNull List<ArenaSlot<?>> getStoppableInstances() {
        return GameInstanceCatalog.select(
                areaManagers,
                remoteWorlds.snapshot(),
                loadedGameManagers::contains,
                game -> true,
                instance -> isStoppableStage(instance.getGameStageEnum()),
                GameInstanceCatalog::canonicalMapName);
    }

    /** Active copies matching one configured map, including one exact remote world match. */
    public @NotNull List<ArenaSlot<?>> getStoppableMapInstances(
            @NotNull GameTypeEnum gameType, @NotNull String mapName) {
        return GameInstanceCatalog.forMap(getStoppableInstances(), gameType, mapName);
    }

    /**
     * Stops one still-registered target only. A played game uses its ordinary end path so scoring,
     * end events and result presentation remain intact; a pre-start run is aborted without points.
     */
    public CompletionStage<GameStopResult> stopGameInstance(
            @NotNull ArenaSlot<?> target, @NotNull String reason) {
        if (Bukkit.isPrimaryThread()) return stopOnServer(target, reason);
        var current = target.currentRunGuard();
        try {
            return CompletableFuture.supplyAsync(
                            () ->
                                    current.getAsBoolean()
                                            ? stopOnServer(target, reason)
                                            : CompletableFuture.completedFuture(
                                                    GameStopResult.NOT_ACTIVE),
                            action -> Bukkit.getScheduler().runTask(plugin, action))
                    .thenCompose(stage -> stage);
        } catch (RuntimeException rejected) {
            return CompletableFuture.failedFuture(rejected);
        }
    }

    private CompletionStage<GameStopResult> stopOnServer(ArenaSlot<?> target, String reason) {
        if (!isRegisteredRuntimeInstance(target))
            return CompletableFuture.completedFuture(GameStopResult.NOT_REGISTERED);

        GameStageEnum stage = target.getGameStageEnum();
        if (!isStoppableStage(stage))
            return CompletableFuture.completedFuture(GameStopResult.NOT_ACTIVE);

        boolean settle = target.currentRun().hasStarted();
        if (target.isRemoteExecution()) {
            return target.remoteDriver()
                    .requestStop(reason, settle)
                    .thenApply(
                            stopped ->
                                    stopped
                                            ? (settle
                                                    ? GameStopResult.SETTLEMENT_STARTED
                                                    : GameStopResult.PRE_START_ABORTED)
                                            : GameStopResult.FAILED);
        }

        if (!settle) {
            return target.withdrawBeforeStart()
                    .thenApply(
                            reset ->
                                    reset
                                            ? GameStopResult.PRE_START_ABORTED
                                            : GameStopResult.FAILED);
        }

        try {
            // This is intentionally the normal end entry, not endGameFinally(): the latter
            // suppresses
            // the visible result phase and is reserved for emergency lifecycle teardown.
            target.endGame();
            return CompletableFuture.completedFuture(
                    isStoppableStage(target.getGameStageEnum())
                            ? GameStopResult.FAILED
                            : GameStopResult.SETTLEMENT_STARTED);
        } catch (RuntimeException failure) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatGameLog(
                                    target.getGameTypeEnum(),
                                    GameInstanceCatalog.canonicalMapName(target),
                                    stage.name(),
                                    MessageConfig.logText(
                                            "logs.games.common.session.admin-stop-tag"),
                                    MessageConfig.logText(
                                            "logs.games.common.session.settlement-failed")),
                            failure);
            return CompletableFuture.completedFuture(GameStopResult.FAILED);
        }
    }

    static boolean isStoppableStage(@NotNull GameStageEnum stage) {
        return stage == GameStageEnum.LOADING
                || stage == GameStageEnum.PREPARATION
                || stage == GameStageEnum.COUNTDOWN
                || stage == GameStageEnum.PROGRESS
                || stage == GameStageEnum.STOPPING;
    }

    boolean isRegisteredRuntimeInstance(@NotNull ArenaSlot<?> target) {
        if (target.isRemoteExecution()) return remoteWorlds.owns(target);
        ArenaSlotManager<?, ?> manager = areaManagers.get(target.getGameTypeEnum());
        return manager != null
                && manager.getRuntimeInstances().stream().anyMatch(instance -> instance == target);
    }

    public ArenaSlot<?> getActiveTeamInstance(ChampionshipTeam team) {
        return participants.activeTeamArea(team);
    }

    public ArenaSlot<?> getTeamCurrentArea(ChampionshipTeam championshipTeam) {
        return participants.teamArea(championshipTeam);
    }

    public boolean isTeamInUse(ChampionshipTeam team) {
        var schedules = plugin.getScheduleManager();
        return getTeamCurrentArea(team) != null
                || schedules != null && schedules.reservesTeam(team, null);
    }

    /** A pending event protects seats without making a player appear in an arena. */
    public boolean hasParticipantAssignment(@NotNull UUID id) {
        var schedules = plugin.getScheduleManager();
        var actor = presence().presenceOf(id);
        return actor.area() != null && !actor.external()
                || schedules != null && schedules.reservesPlayer(id, null);
    }

    public boolean hasGameAssignment(@NotNull UUID id) {
        var schedules = plugin.getScheduleManager();
        return presence().presenceOf(id).area() != null
                || schedules != null && schedules.reservesPlayer(id, null);
    }

    public boolean isWaitingForNextRound(@NotNull UUID uuid) {
        return getNextRoundHoldArea(uuid) != null;
    }

    @Nullable
    public ArenaSlot<?> getNextRoundHoldArea(@NotNull UUID uuid) {
        return participants.waitingArea(uuid);
    }

    @Nullable
    public java.util.function.BooleanSupplier captureRoundHold(UUID id, ArenaSlot<?> area) {
        return participants.captureHold(id, area);
    }

    /** A formal schedule cannot release a test event's reservations. */
    public void releaseRoundTransitionHolds(@NotNull GameTypeEnum game) {
        participants
                .endEvent(game)
                .forEach(
                        (id, instance) -> {
                            Player player = Bukkit.getPlayer(id);
                            if (player != null) instance.recovery().returnToLobby(player);
                            else spectatorManager.onParticipantReleased(id, instance);
                        });
        remoteWorlds.retireWaiting(game);
    }

    public boolean restoreNextRoundHold(@NotNull Player player) {
        ArenaSlot<?> held = participants.waitingArea(player.getUniqueId());
        if (held == null) return false;
        held.prepareParticipantForNextRound(player);
        return true;
    }

    /** Synchronous lifecycle boundary. Move the remaining roster to its next state atomically. */
    public void releaseInstanceParticipants(@NotNull ArenaSlot<?> instance) {
        boolean next = !instance.isDisposed() && instance.isRoundTransitionPending();
        var exit = next ? ParticipantRegistry.Exit.NEXT_ROUND : ParticipantRegistry.Exit.FINISHED;
        // A worker may terminate after reservation but before the queue commits its groups.
        var admission = participants.current(instance);
        Set<UUID> pending =
                admission != null
                                && instance.getRunMode() == GameRunMode.DAILY
                                && plugin.getDailyManager() != null
                        ? plugin.getDailyManager().pendingQueuePlayers(instance)
                        : Set.of();
        var released = participants.release(admission, exit, pending);
        released.forEach(CoreMessages::clearFeedback);
        if (admission != null && !next && plugin.getTeamManager() != null)
            plugin.getTeamManager().retryDeferredRoster();
        if (next) {
            for (UUID id : released) {
                Player player = Bukkit.getPlayer(id);
                if (player != null) instance.prepareParticipantForNextRound(player);
            }
        }
        if (instance.isDisposed()) {
            instance.getSpectatorUniqueIds().forEach(CoreMessages::clearFeedback);
            presence().dispose(instance);
        }
        spectatorManager.onAreaReleased(instance);
        for (UUID id : released) plugin.getVisibilityManager().reconcilePlayer(id);
    }

    public void releaseInstancePlayers(@NotNull ArenaSlot<?> instance, @NotNull Set<UUID> players) {
        for (UUID id : participants.detach(participants.current(instance), players)) {
            CoreMessages.clearFeedback(id);
            spectatorManager.onParticipantReleased(id, instance);
            plugin.getVisibilityManager().reconcilePlayer(id);
        }
    }

    @Nullable
    public ArenaSlot<?> getBasePlayerArea(UUID uuid) {
        var actor = presence().presenceOf(uuid);
        return actor.competitor() ? actor.area() : null;
    }

    @Nullable
    public ArenaSlot<?> getPlayerSpectatorStatus(UUID uuid) {
        return spectatorManager.routes().area(uuid);
    }

    public synchronized boolean spectateArea(
            @NotNull Player player, @NotNull ArenaSlot<?> baseArea) {
        return getPlayerSpectatorStatus(player.getUniqueId()) == null
                && spectatorManager.routes().select(player, baseArea, null);
    }

    /** Opens the live arena selector used by the player-facing spectate command. */
    public void openSpectatorLocations(Player player, ArenaSlot<?> area) {
        spectateMenu.openLocations(player, area);
    }

    public void openSpectateMenu(@NotNull Player player) {
        spectateMenu.open(player);
    }

    /** Opens the nine-slot spectator quick-controls menu. */
    public void openSpectatorControls(@NotNull Player player) {
        spectatorManager.openControls(player);
    }

    /**
     * Applies the same roster restriction as the explicit spectate command. Automatic routing
     * bypasses it.
     */
    public boolean canManuallySpectate(@NotNull Player player) {
        if (!strictTeamViewer(player)) return true;
        if (!hasParticipantAssignment(player.getUniqueId())
                && (plugin.getRankManager().getRound() >= 6
                        || !getLiveSpectatableInstances(player).isEmpty())) return true;
        player.sendMessage(
                ink.ziip.championshipscore.core.config.message.GameMessages.SPECTATOR_IS_PLAYER);
        return false;
    }

    private boolean strictTeamViewer(Player player) {
        if (player.hasPermission(MainCommand.ADMIN_PERMISSION)
                || player.hasPermission(ChampionshipPermissions.REFEREE)) return false;
        boolean dailyLobby =
                plugin.getDailyManager() != null && plugin.getDailyManager().isDailyLobby();
        return shouldEnforceStrictSpectatorRule(
                        Boolean.TRUE.equals(
                                plugin.getConfigurationManager()
                                        .getCCConfig()
                                        .snapshot()
                                        .gameplay()
                                        .strictSpectatorRule()),
                        dailyLobby)
                && plugin.getTeamManager().getTeamByPlayer(player) != null;
    }

    // A viewer switching copies has an assignment too. Only roster seats and reservations block
    // entry.
    static boolean permitsStrictTarget(boolean participant, int completed, GameTypeEnum game) {
        return !participant && (completed >= 6 || FinaleGameRegistry.isRegistered(game));
    }

    static boolean shouldEnforceStrictSpectatorRule(boolean configured, boolean dailyLobby) {
        return configured && !dailyLobby;
    }

    /**
     * Lifecycle-active instances used by internal maintenance checks such as map rename protection.
     */
    public List<ArenaSlot<?>> getSpectatableInstances() {
        return getSpectatableInstances(null);
    }

    /** Instances this viewer may enter, including pre-game arenas for administrators. */
    public List<ArenaSlot<?>> getSpectatableInstances(@Nullable Player viewer) {
        return GameInstanceCatalog.select(
                areaManagers,
                remoteWorlds.snapshot(),
                loadedGameManagers::contains,
                this::isGameEnabled,
                instance ->
                        viewer == null
                                ? isInstanceActivelyRunning(instance)
                                : canJoinSpectatorArea(viewer, instance),
                instance -> instance.getGameConfig().getAreaName());
    }

    /**
     * Live instances shown by the player-facing spectator menu. Unlike the general spectator query,
     * this excludes idle/pre-game map copies and instances that have no participant roster yet.
     */
    public @NotNull List<ArenaSlot<?>> getLiveSpectatableInstances(@Nullable Player viewer) {
        return getSpectatableInstances(viewer).stream()
                .filter(this::isInstanceActivelyRunning)
                .filter(instance -> !instance.getParticipantUniqueIds().isEmpty())
                .toList();
    }

    /**
     * Active copies for one configured map, including Core-side handles for remote world matches.
     */
    public @NotNull List<ArenaSlot<?>> getSpectatableMapInstances(
            @NotNull GameTypeEnum gameType, @NotNull String mapName) {
        return GameInstanceCatalog.forMap(getSpectatableInstances(), gameType, mapName);
    }

    /** Copies for one map that the given viewer is currently allowed to enter. */
    public @NotNull List<ArenaSlot<?>> getSpectatableMapInstances(
            @NotNull Player viewer, @NotNull GameTypeEnum gameType, @NotNull String mapName) {
        return GameInstanceCatalog.forMap(getSpectatableInstances(viewer), gameType, mapName);
    }

    /** Human-readable identity shared by the GUI, direct command and status messages. */
    public @NotNull String getSpectatorDisplayName(@NotNull ArenaSlot<?> instance) {
        String name = instance.getGameConfig().getAreaName();
        if (name == null || name.isBlank()) name = instance.getGameConfig().getConfigName();
        return instance.spectatorDisplayName(name, getSpectatorInstanceToken(instance));
    }

    /**
     * Command token for selecting one copy. Local replicas use their one-based index; remote runs
     * use match ID.
     */
    public @NotNull String getSpectatorInstanceToken(@NotNull ArenaSlot<?> instance) {
        if (instance.isRemoteExecution())
            return instance.remoteDriver().matchId().toString().substring(0, 8);
        return Integer.toString(instance.getCopyIndex() + 1);
    }

    public boolean isInstanceActivelyRunning(@NotNull ArenaSlot<?> instance) {
        return switch (instance.getGameStageEnum()) {
            case LOADING, PREPARATION, COUNTDOWN, PROGRESS -> true;
            default -> false;
        };
    }

    /** Shared command, menu and area-admission policy. */
    public boolean canJoinSpectatorArea(@NotNull Player player, @NotNull ArenaSlot<?> instance) {
        var actor = presence().presenceOf(player.getUniqueId());
        if (actor.editor() != null
                || actor.queuedGame() != null
                || actor.role() == ActorPresence.Role.HELD_INTERMISSION) return false;
        boolean administrator = player.hasPermission(MainCommand.ADMIN_PERMISSION);
        if (instance.isDisposed()
                || !isSpectatingStageAllowed(instance.getGameStageEnum(), administrator))
            return false;
        boolean bye =
                actor.external() && spectatorManager.routes().isByeViewer(player.getUniqueId());
        if (bye && !byeCourt(actor.spectatorArea(), instance)) return false;
        if (strictTeamViewer(player)
                && !bye
                && (!permitsStrictTarget(
                                hasParticipantAssignment(player.getUniqueId()),
                                plugin.getRankManager().getRound(),
                                instance.getGameTypeEnum())
                        || instance.getParticipantUniqueIds().isEmpty())) return false;
        try {
            Location destination = instance.getSpectatorSpawnLocation();
            return destination != null && destination.getWorld() != null;
        } catch (RuntimeException ignored) {
            // Partially configured map-edit drafts must not break the whole selector/completer.
            return false;
        }
    }

    static boolean isSpectatingStageAllowed(@NotNull GameStageEnum stage, boolean administrator) {
        if (isRegularSpectatingStage(stage)) return true;
        return administrator && (stage == GameStageEnum.WAITING || stage == GameStageEnum.LOADING);
    }

    private static boolean isRegularSpectatingStage(@NotNull GameStageEnum stage) {
        return stage == GameStageEnum.PREPARATION
                || stage == GameStageEnum.COUNTDOWN
                || stage == GameStageEnum.PROGRESS;
    }

    private static boolean byeCourt(ArenaSlot<?> home, ArenaSlot<?> target) {
        return home != null
                && home.getGameTypeEnum() == target.getGameTypeEnum()
                && !target.getParticipantUniqueIds().isEmpty()
                && home.getExecutionContext().equals(target.getExecutionContext());
    }

    public boolean leaveSpectating(@NotNull Player player) {
        if (spectatorManager.routes().isByeViewer(player.getUniqueId())) return false;
        var area = getPlayerSpectatorStatus(player.getUniqueId());
        if (area == null) return false;
        area.removeSpectator(player);
        return true;
    }

    public void removeSpectator(UUID id) {
        var area = getPlayerSpectatorStatus(id);
        if (area != null) area.removeSpectator(id);
    }

    public boolean worldInUse(String name) {
        for (var manager : areaManagers.values()) {
            if (manager.protectsWorld(name)) return true;
            if (manager.remoteExecutionConfigured()) continue;
            for (var area : manager.getRuntimeInstances()) {
                if (area.eventWorlds().contains(name)
                        && (area.getGameStageEnum() != GameStageEnum.WAITING
                                || area.hasPendingPreparation()
                                || plugin.getScheduleManager()
                                        .usesMap(
                                                area.getGameTypeEnum(),
                                                area.getGameConfig().getConfigName()))) return true;
            }
        }
        return false;
    }

    public boolean refreshWorld(String name) {
        for (var manager : areaManagers.values()) {
            if (manager.remoteExecutionConfigured()) continue;
            for (var area : manager.getRuntimeInstances()) {
                if (!name.equals(area.getWorldName())) continue;
                area.onWorldMounted();
            }
        }
        return true;
    }

    public Set<String> locatorWorlds() {
        return areaManagers.values().stream()
                .flatMap(manager -> manager.getRuntimeInstances().stream())
                .filter(ArenaSlot<?>::providesLocatorBar)
                .map(ArenaSlot<?>::getWorldName)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public ArenaSlot<?> locatorProvider(UUID id) {
        var instance = presence().activeMatchOf(id);
        return instance != null && instance.providesLocatorBar() ? instance : null;
    }

    public ActorPresenceRegistry presence() {
        return participants.presence;
    }

    /** Pending schedule/test reservations do not themselves imply an active player role. */
    public boolean reservedOutsideMatch(UUID id) {
        var schedules = plugin.getScheduleManager();
        var tests = plugin.getTestSessionManager();
        return schedules != null && schedules.reservesPlayer(id, null)
                || tests != null && tests.ownsRosterMember(id);
    }
}
