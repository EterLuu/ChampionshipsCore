package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.api.ChampionshipPermissions;
import ink.ziip.championshipscore.api.game.battlebox.runtime.BattleBoxArea;
import ink.ziip.championshipscore.api.game.bingo.execution.BingoExecutionRouter;
import ink.ziip.championshipscore.api.game.bingo.execution.LocalBingoExecutionGateway;
import ink.ziip.championshipscore.api.game.bingo.execution.RemoteBingoInstance;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.parkourtag.runtime.ParkourTagArea;
import ink.ziip.championshipscore.api.game.spectate.SpectateMenu;
import ink.ziip.championshipscore.api.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.command.MainCommand;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.logging.LogText;

import lombok.Getter;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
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

    ChampionshipsCore core() {
        return plugin;
    }

    final ParticipantRegistry participants = new ParticipantRegistry();
    private final RemoteBingoSlots remoteBingo = new RemoteBingoSlots(plugin, this);

    public RemoteBingoSlots remoteBingo() {
        return remoteBingo;
    }

    private final GameHotReload hotReload = new GameHotReload(new ReloadHost());
    private final GameManagerHandler gameManagerHandler;
    private final SpectateMenu spectateMenu;
    @Getter private final SpectatorManager spectatorManager;
    @Getter private final BingoExecutionRouter bingoExecutionRouter;
    private final Map<GameTypeEnum, BaseGameInstanceManager<?>> areaManagers;

    public <M extends BaseGameInstanceManager<?>> M manager(GameModule<M> module) {
        return module.resolve(areaManagers);
    }

    /** Lazily parsed from {@link CCConfig#ENABLED_GAMES}; see {@link #getEnabledGames()}. */
    private Set<GameTypeEnum> enabledGames;

    /**
     * Managers that have actually been loaded, including disabled games opened through map editing.
     */
    private final Set<GameTypeEnum> loadedGameManagers = EnumSet.noneOf(GameTypeEnum.class);

    public GameManager(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
        gameManagerHandler = new GameManagerHandler(championshipsCore);
        spectateMenu = new SpectateMenu(championshipsCore, this);
        spectatorManager = new SpectatorManager(championshipsCore, this);
        areaManagers = GameModule.createAll(plugin);
        bingoExecutionRouter =
                new BingoExecutionRouter(
                        new LocalBingoExecutionGateway(
                                admission::startLocalBingo,
                                ignored -> forceEndLocalAreas(GameTypeEnum.Bingo)));
    }

    @Nullable
    public BaseGameInstanceManager<? extends BaseGameInstance> getAreaManager(
            GameTypeEnum gameTypeEnum) {
        return areaManagers.get(gameTypeEnum);
    }

    public boolean isGameManagerLoaded(@NotNull GameTypeEnum gameTypeEnum) {
        return loadedGameManagers.contains(gameTypeEnum);
    }

    /** Returns a bound map's admin teleport anchor, or {@code null} when the world is unbound. */
    @Nullable
    public Location getMapTeleportLocation(@NotNull String worldName) {
        for (GameTypeEnum gameType : GameTypeEnum.values()) {
            BaseGameInstanceManager<? extends BaseGameInstance> manager =
                    areaManagers.get(gameType);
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
        return loadGameManager(gameTypeEnum);
    }

    private boolean loadGameManager(@NotNull GameTypeEnum gameTypeEnum) {
        BaseGameInstanceManager<? extends BaseGameInstance> manager =
                areaManagers.get(gameTypeEnum);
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
        plugin.getLogger()
                .log(
                        Level.INFO,
                        LogText.formatGameLog(
                                gameTypeEnum,
                                "-",
                                MessageConfig.codeText("game-manager.load-game-manager-1"),
                                MessageConfig.codeText("game-manager.load-game-manager-2"),
                                MessageConfig.codeText("game-manager.load-game-manager-3")));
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
            List<String> configured = CCConfig.ENABLED_GAMES;
            if (configured != null) {
                for (String name : configured) {
                    if (name == null) continue;
                    String trimmed = name.trim();
                    boolean matched = false;
                    for (GameTypeEnum type : GameTypeEnum.values()) {
                        if (type.name().equalsIgnoreCase(trimmed)
                                || type.configurationName().equalsIgnoreCase(trimmed)) {
                            parsed.add(type);
                            matched = true;
                            break;
                        }
                    }
                    if (!matched) {
                        plugin.getLogger()
                                .log(
                                        Level.WARNING,
                                        LogText.formatModuleLog(
                                                "GameManager",
                                                MessageConfig.codeText(
                                                        "game-manager.get-enabled-games-1"),
                                                MessageConfig.codeText(
                                                        "game-manager.get-enabled-games-2",
                                                        trimmed)));
                    }
                }
            }
            enabledGames = parsed;
            plugin.getLogger()
                    .log(
                            Level.INFO,
                            LogText.formatModuleLog(
                                    "GameManager",
                                    MessageConfig.codeText("game-manager.load-game-manager-1"),
                                    MessageConfig.codeText(
                                            "game-manager.get-enabled-games-4",
                                            (parsed.isEmpty()
                                                    ? MessageConfig.codeText(
                                                            "game-manager.get-enabled-games-3")
                                                    : parsed))));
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
                    remoteBingo.snapshot().stream()
                            .filter(
                                    instance ->
                                            instance.getGameStageEnum() != GameStageEnum.WAITING)
                            .count();
        }

        public CompletionStage<Void> stopRemoteMatches() {
            return bingoExecutionRouter.forceEnd("configuration-reload");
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

        public void disableRemoteBingo() {
            if (plugin.getRemoteBingoManager() != null) plugin.getRemoteBingoManager().unload();
        }

        public void enableRemoteBingo() {
            if (loadedGameManagers.contains(GameTypeEnum.Bingo)
                    && plugin.getRemoteBingoManager() != null)
                plugin.getRemoteBingoManager().load();
        }

        public void execute(Runnable action) {
            if (!plugin.isEnabled())
                throw new IllegalStateException("plugin disabled during game reload");
            if (Bukkit.isPrimaryThread()) action.run();
            else Bukkit.getScheduler().runTask(plugin, action);
        }
    }

    private final class ReloadArea implements GameHotReload.Area {
        private final BaseGameInstance instance;

        ReloadArea(BaseGameInstance instance) {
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

    public void initializeOnlinePlayer(@NotNull Player player) {
        gameManagerHandler.onPlayerJoin(
                new org.bukkit.event.player.PlayerJoinEvent(
                        player, net.kyori.adventure.text.Component.empty()));
    }

    @Override
    public void load() {
        hotReload.open();
        for (GameTypeEnum gameType : areaManagers.keySet()) {
            if (isGameEnabled(gameType)) {
                loadGameManager(gameType);
            } else {
                plugin.getLogger()
                        .log(
                                Level.INFO,
                                LogText.formatGameLog(
                                        gameType,
                                        "-",
                                        MessageConfig.codeText("game-manager.load-game-manager-1"),
                                        MessageConfig.codeText("game-manager.load-1"),
                                        MessageConfig.codeText("game-manager.load-2")));
            }
        }

        gameManagerHandler.register();
        spectateMenu.start();
        spectatorManager.load();
    }

    @Override
    public void unload() {
        hotReload.close();
        spectateMenu.stop();
        spectatorManager.unload();
        for (GameTypeEnum gameType : EnumSet.copyOf(loadedGameManagers)) {
            BaseGameInstanceManager<? extends BaseGameInstance> manager =
                    areaManagers.get(gameType);
            if (manager != null) manager.unload();
        }
        loadedGameManagers.clear();
        enabledGames = null;
        remoteBingo.close();
        participants.clear();

        gameManagerHandler.unRegister();
    }

    /**
     * Force-ends every currently-running area of the given game (any area not in WAITING). Used by
     * the schedule "delete current game" flow to scrap a broken/in-progress game before clearing
     * its records. Calls {@link BaseGameInstance#endGameFinally()}, which removes players and
     * resets the instance.
     */
    public void forceEndAreas(@NotNull GameTypeEnum gameTypeEnum) {
        if (gameTypeEnum == GameTypeEnum.Bingo) {
            bingoExecutionRouter.forceEnd("formal-event-force-end");
            return;
        }
        forceEndLocalAreas(gameTypeEnum);
    }

    /**
     * Emergency-stops only formal EVENT ownership, leaving concurrent DAILY/GAME copies untouched.
     */
    public void forceEndEventAreas(@NotNull GameTypeEnum gameTypeEnum) {
        if (gameTypeEnum == GameTypeEnum.Bingo) {
            for (var remote : remoteBingo.snapshot()) {
                if (!remote.isFormalEventRun()) continue;
                if (remote.isPostGamePending()) remote.completePostGame(false);
                else
                    plugin.getRemoteBingoManager()
                            .stopMatch(
                                    remote.matchId(),
                                    "formal-event-force-end",
                                    remote.currentRun().hasStarted());
            }
        }
        BaseGameInstanceManager<?> manager = areaManagers.get(gameTypeEnum);
        if (manager == null) return;
        for (BaseGameInstance instance : manager.getRuntimeInstances()) {
            if (instance.getRunMode() == GameRunMode.EVENT
                    && instance.getGameStageEnum() != GameStageEnum.WAITING) {
                if (instance.currentRun().hasStarted() || instance.isPostGamePending())
                    instance.endGameFinally();
                else instance.abortAndReset();
            }
        }
    }

    /** Rolls back a failed formal start/transition without scoring any parallel instance. */
    public CompletionStage<Void> abortEventAreas(@NotNull GameTypeEnum game) {
        List<BaseGameInstance> areas = new ArrayList<>();
        var manager = areaManagers.get(game);
        if (manager != null) areas.addAll(manager.getRuntimeInstances());
        if (game == GameTypeEnum.Bingo) areas.addAll(remoteBingo.snapshot());
        return abortEventAreas(game, areas);
    }

    public CompletionStage<Void> abortEventAreas(
            GameTypeEnum game, Collection<BaseGameInstance> areas) {
        List<CompletableFuture<Boolean>> releases = new ArrayList<>();
        for (var instance : areas) {
            if (!instance.isFormalEventRun()
                    || instance.getGameTypeEnum() != game
                    || instance.isDisposed()
                    || instance.getGameStageEnum() == GameStageEnum.WAITING) continue;
            try {
                if (instance instanceof RemoteBingoInstance remote) {
                    if (remote.isPostGamePending()) remote.completePostGame(false);
                    else
                        releases.add(
                                plugin.getRemoteBingoManager()
                                        .stopMatch(remote.matchId(), "event-aborted", false)
                                        .toCompletableFuture());
                } else releases.add(instance.abortAndReset());
            } catch (RuntimeException failure) {
                releases.add(CompletableFuture.failedFuture(failure));
            }
        }
        return CompletableFuture.allOf(releases.toArray(CompletableFuture[]::new))
                .thenRun(
                        () -> {
                            if (releases.stream()
                                    .anyMatch(result -> !Boolean.TRUE.equals(result.join())))
                                throw new IllegalStateException(
                                        "Not all formal arenas were released for " + game);
                        });
    }

    public boolean hasActiveEventAreas(@NotNull GameTypeEnum gameTypeEnum) {
        BaseGameInstanceManager<?> manager = areaManagers.get(gameTypeEnum);
        if (manager == null) return false;
        return manager.getRuntimeInstances().stream()
                .anyMatch(
                        instance ->
                                instance.isFormalEventRun()
                                        && instance.getGameStageEnum() != GameStageEnum.WAITING);
    }

    private void forceEndLocalAreas(@NotNull GameTypeEnum gameTypeEnum) {
        BaseGameInstanceManager<?> manager = areaManagers.get(gameTypeEnum);
        if (manager == null) return;
        for (BaseGameInstance instance : manager.getRuntimeInstances()) {
            if (instance.getGameStageEnum() != GameStageEnum.WAITING) {
                instance.endGameFinally();
            }
        }
    }

    /**
     * Every exact runtime target which an administrator can stop. This deliberately includes
     * pre-start stages so a stuck preload/countdown can be reset without touching sibling copies.
     */
    public @NotNull List<BaseGameInstance> getStoppableInstances() {
        return GameInstanceCatalog.select(
                areaManagers,
                remoteBingo.snapshot(),
                loadedGameManagers::contains,
                game -> true,
                instance -> isStoppableStage(instance.getGameStageEnum()),
                GameInstanceCatalog::canonicalMapName);
    }

    /** Active copies matching one configured map, including one exact remote Bingo match. */
    public @NotNull List<BaseGameInstance> getStoppableMapInstances(
            @NotNull GameTypeEnum gameType, @NotNull String mapName) {
        return GameInstanceCatalog.forMap(getStoppableInstances(), gameType, mapName);
    }

    /**
     * Stops one still-registered target only. A played game uses its ordinary end path so scoring,
     * end events and result presentation remain intact; a pre-start run is aborted without points.
     */
    public CompletionStage<GameStopResult> stopGameInstance(
            @NotNull BaseGameInstance target, @NotNull String reason) {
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

    private CompletionStage<GameStopResult> stopOnServer(BaseGameInstance target, String reason) {
        if (!isRegisteredRuntimeInstance(target))
            return CompletableFuture.completedFuture(GameStopResult.NOT_REGISTERED);

        GameStageEnum stage = target.getGameStageEnum();
        if (!isStoppableStage(stage))
            return CompletableFuture.completedFuture(GameStopResult.NOT_ACTIVE);

        boolean settle = target.currentRun().hasStarted();
        if (target instanceof RemoteBingoInstance remote) {
            return plugin.getRemoteBingoManager()
                    .stopMatch(remote.matchId(), reason, settle)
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
                                    MessageConfig.codeText("game-manager.stop-game-instance-1"),
                                    MessageConfig.codeText("game-manager.stop-game-instance-2")),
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

    boolean isRegisteredRuntimeInstance(@NotNull BaseGameInstance target) {
        if (target instanceof RemoteBingoInstance remote) return remoteBingo.owns(remote);
        BaseGameInstanceManager<? extends BaseGameInstance> manager =
                areaManagers.get(target.getGameTypeEnum());
        return manager != null
                && manager.getRuntimeInstances().stream().anyMatch(instance -> instance == target);
    }

    public BaseGameInstance getActiveTeamInstance(ChampionshipTeam team) {
        return participants.activeTeamArea(team);
    }

    public BaseGameInstance getTeamCurrentArea(ChampionshipTeam championshipTeam) {
        return participants.teamArea(championshipTeam);
    }

    /** Editor entry and delayed restores must respect every owner, including round holds. */
    public boolean hasGameAssignment(@NotNull UUID id) {
        return getBasePlayerArea(id) != null
                || isWaitingForNextRound(id)
                || getPlayerSpectatorStatus(id) != null;
    }

    public boolean isWaitingForNextRound(@NotNull UUID uuid) {
        return participants.waitingArea(uuid) != null;
    }

    @Nullable
    public BaseGameInstance getNextRoundHoldArea(@NotNull UUID uuid) {
        return participants.waitingArea(uuid);
    }

    @Nullable
    public java.util.function.BooleanSupplier captureRoundHold(UUID id, BaseGameInstance area) {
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
        if (game == GameTypeEnum.Bingo) remoteBingo.retireWaiting();
    }

    public boolean restoreNextRoundHold(@NotNull Player player) {
        BaseGameInstance held = participants.waitingArea(player.getUniqueId());
        if (held == null) return false;
        held.prepareParticipantForNextRound(player);
        return true;
    }

    /** Synchronous lifecycle boundary. Move the remaining roster to its next state atomically. */
    public void releaseInstanceParticipants(@NotNull BaseGameInstance instance) {
        boolean next = !instance.isDisposed() && instance.isRoundTransitionPending();
        var released =
                participants.release(
                        participants.current(instance),
                        next
                                ? ParticipantRegistry.Exit.NEXT_ROUND
                                : ParticipantRegistry.Exit.FINISHED);
        if (next) {
            for (UUID id : released) {
                Player player = Bukkit.getPlayer(id);
                if (player != null) instance.prepareParticipantForNextRound(player);
            }
        }
        spectatorManager.onAreaReleased(instance);
        for (UUID id : released) plugin.getVisibilityManager().reconcilePlayer(id);
    }

    public void releaseInstancePlayers(
            @NotNull BaseGameInstance instance, @NotNull Set<UUID> players) {
        for (UUID id : participants.detach(participants.current(instance), players)) {
            spectatorManager.onParticipantReleased(id, instance);
            plugin.getVisibilityManager().reconcilePlayer(id);
        }
    }

    @Nullable
    public BaseGameInstance getBasePlayerArea(UUID uuid) {
        return participants.playerArea(uuid);
    }

    @Nullable
    public BaseGameInstance getPlayerSpectatorStatus(UUID uuid) {
        return spectatorManager.routes().area(uuid);
    }

    public synchronized boolean spectateArea(
            @NotNull Player player, @NotNull BaseGameInstance baseArea) {
        return getPlayerSpectatorStatus(player.getUniqueId()) == null
                && spectatorManager.routes().select(player, baseArea, null);
    }

    /** Opens the live arena selector used by the player-facing spectate command. */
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
        if (player.hasPermission(MainCommand.ADMIN_PERMISSION)) return true;
        boolean dailyLobby =
                plugin.getDailyManager() != null && plugin.getDailyManager().isDailyLobby();
        if (!shouldEnforceStrictSpectatorRule(
                Boolean.TRUE.equals(CCConfig.STRICT_SPECTATOR_RULE), dailyLobby)) return true;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (plugin.getRankManager().getRound() != 7
                && team != null
                && !player.hasPermission(ChampionshipPermissions.REFEREE)) {
            player.sendMessage(
                    ink.ziip.championshipscore.configuration.config.message.GameMessages
                            .SPECTATOR_IS_PLAYER);
            return false;
        }
        return true;
    }

    static boolean shouldEnforceStrictSpectatorRule(boolean configured, boolean dailyLobby) {
        return configured && !dailyLobby;
    }

    /**
     * Lifecycle-active instances used by internal maintenance checks such as map rename protection.
     */
    public List<BaseGameInstance> getSpectatableInstances() {
        return getSpectatableInstances(null);
    }

    /** Instances this viewer may enter, including pre-game arenas for administrators. */
    public List<BaseGameInstance> getSpectatableInstances(@Nullable Player viewer) {
        return GameInstanceCatalog.select(
                areaManagers,
                remoteBingo.snapshot(),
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
    public @NotNull List<BaseGameInstance> getLiveSpectatableInstances(@Nullable Player viewer) {
        return getSpectatableInstances(viewer).stream()
                .filter(this::isInstanceActivelyRunning)
                .filter(instance -> !instance.getParticipantUniqueIds().isEmpty())
                .toList();
    }

    /**
     * Active copies for one configured map, including Core-side handles for remote Bingo matches.
     */
    public @NotNull List<BaseGameInstance> getSpectatableMapInstances(
            @NotNull GameTypeEnum gameType, @NotNull String mapName) {
        return GameInstanceCatalog.forMap(getSpectatableInstances(), gameType, mapName);
    }

    /** Copies for one map that the given viewer is currently allowed to enter. */
    public @NotNull List<BaseGameInstance> getSpectatableMapInstances(
            @NotNull Player viewer, @NotNull GameTypeEnum gameType, @NotNull String mapName) {
        return GameInstanceCatalog.forMap(getSpectatableInstances(viewer), gameType, mapName);
    }

    /** Human-readable identity shared by the GUI, direct command and status messages. */
    public @NotNull String getSpectatorDisplayName(@NotNull BaseGameInstance instance) {
        String name = instance.getGameConfig().getAreaName();
        if (name == null || name.isBlank()) name = instance.getGameConfig().getConfigName();
        if (instance instanceof RemoteBingoInstance remote)
            return GameMessages.SPECTATOR_DISPLAY_REMOTE
                    .replace("%area%", name)
                    .replace("%token%", remote.matchId().toString().substring(0, 8));
        if (instance instanceof ParkourTagArea || instance instanceof BattleBoxArea)
            return GameMessages.SPECTATOR_DISPLAY_COPY
                    .replace("%area%", name)
                    .replace("%token%", Integer.toString(instance.getCopyIndex() + 1));
        if (instance instanceof ink.ziip.championshipscore.api.game.acerace.runtime.AceRaceArea)
            return GameMessages.SPECTATOR_DISPLAY_INSTANCE
                    .replace("%area%", name)
                    .replace("%token%", Integer.toString(instance.getCopyIndex() + 1));
        return name;
    }

    /**
     * Command token for selecting one copy. Local replicas use their one-based index; remote runs
     * use match ID.
     */
    public @NotNull String getSpectatorInstanceToken(@NotNull BaseGameInstance instance) {
        if (instance instanceof RemoteBingoInstance remote)
            return remote.matchId().toString().substring(0, 8);
        return Integer.toString(instance.getCopyIndex() + 1);
    }

    public boolean isInstanceActivelyRunning(@NotNull BaseGameInstance instance) {
        return switch (instance.getGameStageEnum()) {
            case LOADING, PREPARATION, COUNTDOWN, PROGRESS -> true;
            default -> false;
        };
    }

    /** Shared command, menu and area-admission policy. */
    public boolean canJoinSpectatorArea(
            @NotNull Player player, @NotNull BaseGameInstance instance) {
        if (plugin.getPrepareSessionManager().isEditing(player.getUniqueId())) return false;
        boolean administrator = player.hasPermission(MainCommand.ADMIN_PERMISSION);
        if (instance.isDisposed()
                || !isSpectatingStageAllowed(instance.getGameStageEnum(), administrator))
            return false;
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

    public boolean leaveSpectating(@NotNull Player player) {
        var area = getPlayerSpectatorStatus(player.getUniqueId());
        if (area == null) return false;
        area.removeSpectator(player);
        return true;
    }

    public void removeSpectator(UUID id) {
        var area = getPlayerSpectatorStatus(id);
        if (area != null) area.removeSpectator(id);
    }
}
