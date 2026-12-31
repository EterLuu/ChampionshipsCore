package ink.ziip.championshipscore;

import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.chat.PublicChatMuteManager;
import ink.ziip.championshipscore.core.command.CommandManager;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.manager.ConfigurationManager;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.daily.stats.DailyStatsManager;
import ink.ziip.championshipscore.core.daily.web.WebLeaderboardManager;
import ink.ziip.championshipscore.core.database.DatabaseManager;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.gui.AnvilInputMenu;
import ink.ziip.championshipscore.core.integration.papi.PlaceholderManager;
import ink.ziip.championshipscore.core.integration.worldedit.WorldEditManager;
import ink.ziip.championshipscore.core.listener.ListenerManager;
import ink.ziip.championshipscore.core.logging.CCLogManager;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.core.presentation.sidebar.CoreSidebarManager;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.core.redis.RedisManager;
import ink.ziip.championshipscore.core.schedule.ScheduleManager;
import ink.ziip.championshipscore.core.test.TestSessionManager;
import ink.ziip.championshipscore.core.util.glow.GlowingEntities;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.core.vote.VoteManager;
import ink.ziip.championshipscore.core.vote.VotePoolStore;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.games.buildmart.command.BuildMartBlueprintMainCommand;
import ink.ziip.championshipscore.games.placeholder.GamePlaceholders;
import ink.ziip.championshipscore.games.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldManager;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.player.ScopedLocatorBar;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;

import lombok.AccessLevel;
import lombok.Getter;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Composition root for one enable generation. Construction and activation are separate: the
 * database barrier and online-player recovery both run before admission opens.
 */
@Getter
final class CoreServices implements AutoCloseable {
    @Getter(AccessLevel.NONE)
    private final ChampionshipsCore plugin;

    @Getter(AccessLevel.NONE)
    private final LifecycleGraph graph;

    @Getter(AccessLevel.NONE)
    private CompletionStage<Void> databaseReady;

    private MovementAuthority movementAuthority;
    private TeamManager teamManager;
    private PlayerManager playerManager;
    private EventStateStore eventStateStore;
    private VotePoolStore votePoolStore;
    private PublicChatMuteManager publicChatMuteManager;
    private ListenerManager listenerManager;
    private ConfigurationManager configurationManager;
    private DatabaseManager databaseManager;
    private RedisManager redisManager;
    private CommandManager commandManager;
    private WorldEditManager worldEditManager;
    private GameManager gameManager;
    private TestSessionManager testSessionManager;
    private PlayerVisibilityManager visibilityManager;
    private ScopedLocatorBar locatorBar;
    private SpectatorProtocolGateway playerPackets;
    private RemoteWorldManager remoteWorldManager;
    private RankManager rankManager;
    private WorldManager worldManager;
    private GlowingEntities glowingEntities;
    private PlaceholderManager placeholderManager;
    private VoteManager voteManager;
    private ScheduleManager scheduleManager;
    private PrepareSessionManager prepareSessionManager;
    private AnvilInputMenu anvilInputMenu;
    private CoreSidebarManager sidebarManager;
    private DailyManager dailyManager;
    private DailyStatsManager dailyStatsManager;
    private WebLeaderboardManager webLeaderboardManager;
    private CCLogManager logManager;

    @Getter(AccessLevel.NONE)
    private final Duration transportTimeout;

    @Getter(AccessLevel.NONE)
    private volatile boolean closed;

    CoreServices(ChampionshipsCore plugin) {
        this(plugin, Duration.ofSeconds(10));
    }

    CoreServices(ChampionshipsCore plugin, Duration transportTimeout) {
        this.transportTimeout = transportTimeout;
        this.plugin = plugin;
        graph =
                new LifecycleGraph(
                        (stage, error) ->
                                plugin.getLogger()
                                        .log(Level.SEVERE, "Cleanup failed for " + stage, error));
        graph.register(
                CCLogManager.class,
                () -> logManager = CCLogManager.install(plugin),
                this::closeLog);
    }

    void installLogging() {
        graph.start(CCLogManager.class);
    }

    CompletionStage<Void> begin() {
        movementAuthority = new MovementAuthority();
        graph.register(
                MovementAuthority.class,
                () -> movementAuthority.register(plugin),
                movementAuthority::close,
                CCLogManager.class);
        configurationManager = new ConfigurationManager(plugin);
        manager(configurationManager, MovementAuthority.class);
        // Constructors of menus and game definitions may read language resources.
        graph.start(ConfigurationManager.class);

        databaseManager = new DatabaseManager(plugin);
        graph.register(
                DatabaseManager.class,
                () -> databaseReady = databaseManager.loadAsync(),
                databaseManager::unload,
                ConfigurationManager.class);
        anvilInputMenu = new AnvilInputMenu(plugin);
        graph.beforeShutdown(
                () -> {
                    if (remoteWorldManager != null) remoteWorldManager.withdrawLobby();
                });
        graph.beforeShutdown(anvilInputMenu::close);
        graph.register(
                GlowingEntities.class,
                () -> glowingEntities = new GlowingEntities(plugin),
                () -> {
                    if (glowingEntities != null) glowingEntities.disable();
                },
                ConfigurationManager.class);
        graph.start(GlowingEntities.class);
        redisManager = new RedisManager(plugin);
        playerManager = new PlayerManager(plugin);
        eventStateStore = new EventStateStore(plugin);
        votePoolStore = new VotePoolStore(plugin);
        publicChatMuteManager = new PublicChatMuteManager(plugin);
        testSessionManager = new TestSessionManager(plugin);
        listenerManager = new ListenerManager(plugin);
        commandManager = new CommandManager(plugin, BuildMartBlueprintMainCommand::new);
        teamManager = new TeamManager(plugin);
        worldEditManager = new WorldEditManager(plugin);
        gameManager = new GameManager(plugin, GameModule::createAll);
        visibilityManager = new PlayerVisibilityManager(plugin);
        remoteWorldManager = new RemoteWorldManager(plugin);
        prepareSessionManager = new PrepareSessionManager(plugin);
        var ranks = new RankManager(plugin);
        rankManager = ranks;
        worldManager = new WorldManager(plugin);
        placeholderManager = new PlaceholderManager(plugin, new GamePlaceholders());
        voteManager = new VoteManager(plugin, ranks);
        scheduleManager = new ScheduleManager(plugin);
        sidebarManager = new CoreSidebarManager(plugin);
        var stats = new DailyStatsManager(plugin);
        var daily = new DailyManager(plugin, stats);
        dailyStatsManager = stats;
        dailyManager = daily;
        webLeaderboardManager = new WebLeaderboardManager(plugin, daily, stats);

        registerRuntime();
        graph.start(DatabaseManager.class);
        return databaseReady.thenCompose(
                ignored ->
                        databaseManager.execute(
                                () -> {
                                    eventStateStore.reloadFromDatabase();
                                    votePoolStore.reloadFromDatabase();
                                    publicChatMuteManager.prepare();
                                }));
    }

    private void manager(BaseManager service, Class<?>... dependencies) {
        graph.register(service.getClass(), service::load, service::unload, dependencies);
    }

    void registerRuntime() {
        manager(publicChatMuteManager, DatabaseManager.class);
        manager(worldManager, DatabaseManager.class);
        manager(playerManager, DatabaseManager.class);
        manager(teamManager, PlayerManager.class);
        manager(rankManager, TeamManager.class);
        manager(redisManager, RankManager.class);
        manager(worldEditManager, WorldManager.class);
        graph.register(
                SpectatorProtocolGateway.class,
                this::installPackets,
                () -> {
                    if (playerPackets != null) playerPackets.close();
                    playerPackets = null;
                },
                TeamManager.class);
        manager(visibilityManager, SpectatorProtocolGateway.class);
        graph.register(
                ScopedLocatorBar.class,
                () ->
                        locatorBar =
                                new ScopedLocatorBar(
                                        plugin,
                                        visibilityManager::locatorAudiences,
                                        gameManager::locatorWorlds),
                () -> {
                    if (locatorBar != null) locatorBar.close();
                    locatorBar = null;
                },
                PlayerVisibilityManager.class);

        // Bingo's execution mode is immutable from construction, independent of map loading.
        // Start transport first so arena disposal and test lease revocation precede its shutdown.
        // Activation runs on the global scheduler after this synchronous graph traversal.
        manager(remoteWorldManager, RedisManager.class, PlayerVisibilityManager.class);
        manager(testSessionManager, RemoteWorldManager.class);
        manager(
                gameManager,
                WorldEditManager.class,
                TestSessionManager.class,
                GlowingEntities.class);
        manager(dailyStatsManager, DatabaseManager.class);
        manager(dailyManager, GameManager.class, DailyStatsManager.class);
        manager(webLeaderboardManager, DailyManager.class);
        manager(prepareSessionManager, GameManager.class);
        manager(voteManager, RankManager.class, PrepareSessionManager.class);
        manager(scheduleManager, VoteManager.class, GameManager.class);
        manager(placeholderManager, ScheduleManager.class, DailyManager.class);
        manager(
                commandManager,
                PublicChatMuteManager.class,
                PlaceholderManager.class,
                PrepareSessionManager.class);
        manager(sidebarManager, ScheduleManager.class, DailyManager.class);
        graph.register(
                OnlineRecovery.class,
                this::recoverOnlinePlayers,
                () -> {},
                CommandManager.class,
                CoreSidebarManager.class,
                WebLeaderboardManager.class,
                ScopedLocatorBar.class);
        manager(listenerManager, OnlineRecovery.class);
    }

    private static final class OnlineRecovery {}

    void activate() {
        graph.start(ListenerManager.class);
    }

    CompletionStage<Void> awaitStartupReadiness() {
        var maps = gameManager.whenInitialMapsLoaded();
        if (!Boolean.TRUE.equals(CCConfig.REDIS_ENABLED)) return maps;

        // Bound only this wait. Redis retries and late activation must survive a degraded boot.
        var transport =
                CompletableFuture.allOf(
                                redisManager.whenReady().toCompletableFuture(),
                                remoteWorldManager
                                        .whenInitialActivationComplete()
                                        .toCompletableFuture())
                        .orTimeout(transportTimeout.toMillis(), TimeUnit.MILLISECONDS)
                        .exceptionally(this::degradeTransport);
        return CompletableFuture.allOf(maps.toCompletableFuture(), transport);
    }

    private Void degradeTransport(Throwable failure) {
        if (closed) return null;
        var cause =
                failure instanceof java.util.concurrent.CompletionException
                                && failure.getCause() != null
                        ? failure.getCause()
                        : failure;
        plugin.getLogger()
                .warning(
                        LogText.formatModuleLog(
                                "Bootstrap",
                                MessageConfig.logText("logs.bootstrap.startup-tag"),
                                MessageConfig.logText(
                                        "logs.bootstrap.transport-degraded",
                                        transportTimeout.toMillis(),
                                        cause.getClass().getSimpleName())));
        return null;
    }

    private void installPackets() {
        playerPackets =
                new SpectatorProtocolGateway(
                        plugin,
                        gameManager.getSpectatorManager()::isGameSpectator,
                        inventory ->
                                inventory.getHolder(false)
                                                instanceof
                                                ink.ziip.championshipscore.core.gui.MenuInventory
                                        || ink.ziip.championshipscore.platform.bukkit.gui
                                                .PlayerListMenu.owns(inventory)
                                        || ink.ziip.championshipscore.platform.bukkit.gui
                                                .BingoCardMenu.owns(inventory));
        playerPackets.startViews(
                id ->
                        new SpectatorProtocolGateway.Identity(
                                gameManager.presence().presenceOf(id).displayRole(),
                                ink.ziip.championshipscore.core.config.message.GuiConfig
                                        .spectatorView()));
    }

    private void recoverOnlinePlayers() {
        if (!plugin.getServer().getOnlineMode()) {
            // Keep the proxy trust requirement visible on the console on every backend boot.
            String notice =
                    LogText.formatModuleLog(
                            "Security",
                            "OfflineMode",
                            MessageConfig.logText("logs.bootstrap.offline-mode-warning"));
            if (logManager != null) logManager.important(notice);
            else plugin.getLogger().info(notice);
        }

        for (org.bukkit.entity.Player player : plugin.getServer().getOnlinePlayers())
            gameManager.initializeOnlinePlayer(player);
        if (testSessionManager != null) testSessionManager.recoverOnlineDeveloperStates();
    }

    private void closeLog() {
        if (logManager != null) {
            logManager.important(
                    LogText.formatModuleLog(
                            "Bootstrap",
                            MessageConfig.logText("logs.shutdown.tag"),
                            MessageConfig.logText("logs.shutdown.completed")));
            logManager.close();
            logManager = null;
        }
    }

    @Override
    public void close() {
        closed = true;
        graph.close();
    }
}
