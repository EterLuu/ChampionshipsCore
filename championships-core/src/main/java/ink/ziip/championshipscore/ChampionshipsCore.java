package ink.ziip.championshipscore;

import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.api.chat.PublicChatMuteManager;
import ink.ziip.championshipscore.api.daily.DailyManager;
import ink.ziip.championshipscore.api.daily.DailyStatsManager;
import ink.ziip.championshipscore.api.daily.WebLeaderboardManager;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.api.game.bingo.execution.RemoteBingoManager;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.gui.AnvilInputMenu;
import ink.ziip.championshipscore.api.player.PlayerManager;
import ink.ziip.championshipscore.api.player.event.PlayerIdentityMigrationEvent;
import ink.ziip.championshipscore.api.player.event.PlayerNameChangeEvent;
import ink.ziip.championshipscore.api.player.event.PlayerUnknownRemovalEvent;
import ink.ziip.championshipscore.api.rank.RankManager;
import ink.ziip.championshipscore.api.schedule.ScheduleManager;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.api.test.TestSessionManager;
import ink.ziip.championshipscore.api.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.api.vote.VoteManager;
import ink.ziip.championshipscore.command.CommandManager;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.manager.ConfigurationManager;
import ink.ziip.championshipscore.database.DatabaseManager;
import ink.ziip.championshipscore.integration.papi.PlaceholderManager;
import ink.ziip.championshipscore.integration.worldedit.WorldEditManager;
import ink.ziip.championshipscore.listener.BootstrapAdmissionGate;
import ink.ziip.championshipscore.listener.ListenerManager;
import ink.ziip.championshipscore.logging.CCLogManager;
import ink.ziip.championshipscore.logging.LogText;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.presentation.sidebar.CoreSidebarManager;
import ink.ziip.championshipscore.redis.RedisManager;
import ink.ziip.championshipscore.util.glow.GlowingEntities;
import ink.ziip.championshipscore.util.world.WorldManager;

import lombok.AccessLevel;
import lombok.Getter;

import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;

@Getter
public final class ChampionshipsCore extends JavaPlugin {
    @Getter private static ChampionshipsCore instance;
    private boolean loaded;
    private MovementAuthority movementAuthority;
    private TeamManager teamManager;
    private PlayerManager playerManager;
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
    private ink.ziip.championshipscore.platform.bukkit.player.ScopedLocatorBar locatorBar;
    private ink.ziip.championshipscore.platform.bukkit.player.PlayerPacketPresentation
            playerPackets;
    private RemoteBingoManager remoteBingoManager;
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
    private final Set<BaseManager> startedManagers =
            Collections.newSetFromMap(new IdentityHashMap<>());

    private long bootstrapGeneration;
    private volatile boolean bootstrapReady;

    @Getter(AccessLevel.NONE)
    private final BootstrapAdmissionGate admissionGate =
            new BootstrapAdmissionGate(() -> bootstrapReady || !isEnabled());

    private final List<PlayerNameChangeEvent> pendingNameChanges = new ArrayList<>();

    @Override
    public void onEnable() {
        long generation = ++bootstrapGeneration;
        instance = this;
        synchronized (pendingNameChanges) {
            loaded = true;
            bootstrapReady = false;
        }
        Bukkit.getPluginManager().registerEvents(admissionGate, this);
        Bukkit.getPluginManager()
                .registerEvents(
                        new Listener() {
                            @EventHandler
                            public void onPlayerNameChange(PlayerNameChangeEvent event) {
                                handlePlayerNameChange(event);
                            }

                            @EventHandler
                            public void onPlayerIdentityMigration(
                                    PlayerIdentityMigrationEvent event) {
                                handlePlayerIdentityMigration(event);
                            }

                            @EventHandler
                            public void onPlayerUnknownRemoval(PlayerUnknownRemovalEvent event) {
                                handlePlayerUnknownRemoval(event);
                            }
                        },
                        this);
        logManager = CCLogManager.install(this);

        java.util.List<String> missingDependencies =
                java.util.stream.Stream.of("packetevents", "PlaceholderAPI", "FastAsyncWorldEdit")
                        .filter(name -> Bukkit.getPluginManager().getPlugin(name) == null)
                        .toList();
        if (!missingDependencies.isEmpty()) {
            loaded = false;
            String message =
                    LogText.formatModuleLog(
                            "Bootstrap",
                            MessageConfig.codeText("championships-core.on-enable-1"),
                            MessageConfig.codeText(
                                    "championships-core.on-enable-2",
                                    String.join(", ", missingDependencies)));
            if (logManager != null) logManager.important(message);
            else getLogger().severe(message);
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        movementAuthority = new MovementAuthority();
        movementAuthority.register(this);
        configurationManager = new ConfigurationManager(this);
        // GUI definitions can be referenced by static menu descriptors while the remaining managers
        // are constructed, so language resources must be ready before those classes initialize.
        loadManager(configurationManager);
        databaseManager = new DatabaseManager(this);
        redisManager = new RedisManager(this);
        anvilInputMenu = new AnvilInputMenu(this);
        playerManager = new PlayerManager(this);
        publicChatMuteManager = new PublicChatMuteManager(this);
        testSessionManager = new TestSessionManager(this);
        listenerManager = new ListenerManager(this);
        commandManager = new CommandManager(this);
        teamManager = new TeamManager(this);
        worldEditManager = new WorldEditManager(this);
        gameManager = new GameManager(this);
        visibilityManager = new PlayerVisibilityManager(this);
        remoteBingoManager = new RemoteBingoManager(this);
        prepareSessionManager = new PrepareSessionManager(this);
        rankManager = new RankManager(this);
        worldManager = new WorldManager(this);
        glowingEntities = new GlowingEntities(this);
        placeholderManager = new PlaceholderManager(this);
        voteManager = new VoteManager(this);
        scheduleManager = new ScheduleManager(this);
        sidebarManager = new CoreSidebarManager(this);
        dailyStatsManager = new DailyStatsManager(this);
        dailyManager = new DailyManager(this, dailyStatsManager);
        webLeaderboardManager = new WebLeaderboardManager(this, dailyManager, dailyStatsManager);

        // Database connection and schema migration may take seconds and must not freeze the server.
        // The remaining managers are activated on the server thread only after this prerequisite
        // succeeds.
        startedManagers.add(databaseManager);
        databaseManager
                .loadAsync()
                .whenComplete(
                        (ignored, failure) -> {
                            try {
                                getServer()
                                        .getScheduler()
                                        .runTask(this, () -> finishBootstrap(generation, failure));
                            } catch (RuntimeException schedulingFailure) {
                                getLogger()
                                        .log(
                                                Level.SEVERE,
                                                "Unable to finish ChampionshipsCore bootstrap",
                                                schedulingFailure);
                            }
                        });
    }

    private void finishBootstrap(long generation, Throwable failure) {
        if (generation != bootstrapGeneration || !loaded || !isEnabled()) return;
        if (failure != null) {
            loaded = false;
            if (logManager != null)
                logManager.important(
                        LogText.formatModuleLog(
                                "Bootstrap",
                                MessageConfig.codeText("championships-core.finish-bootstrap-1"),
                                MessageConfig.codeText("championships-core.finish-bootstrap-2")));
            getLogger().log(Level.SEVERE, "Database bootstrap failed", failure);
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        try {
            finishManagerBootstrap();
        } catch (RuntimeException bootstrapFailure) {
            loaded = false;
            getLogger()
                    .log(
                            Level.SEVERE,
                            "Manager bootstrap failed; disabling ChampionshipsCore",
                            bootstrapFailure);
            Bukkit.getPluginManager().disablePlugin(this);
        }
    }

    private void finishManagerBootstrap() {
        // Plugin startup logic
        loadManager(publicChatMuteManager);
        loadManager(testSessionManager);
        loadManager(worldManager);

        loadManager(playerManager);
        loadManager(teamManager);
        loadManager(rankManager);
        loadManager(redisManager);

        loadManager(worldEditManager);

        playerPackets =
                new ink.ziip.championshipscore.platform.bukkit.player.PlayerPacketPresentation(
                        this, gameManager.getSpectatorManager()::isGameSpectator);
        loadManager(gameManager);
        loadManager(visibilityManager);
        locatorBar =
                new ink.ziip.championshipscore.platform.bukkit.player.ScopedLocatorBar(
                        this,
                        visibilityManager::locatorAudiences,
                        () ->
                                gameManager
                                        .manager(GameModule.HOTY_CODY_DUSKY)
                                        .getRuntimeInstances()
                                        .stream()
                                        .map(
                                                ink.ziip.championshipscore.api.game.instance
                                                                .BaseGameInstance
                                                        ::getWorldName)
                                        .collect(java.util.stream.Collectors.toUnmodifiableSet()));
        loadManager(remoteBingoManager);
        loadManager(dailyStatsManager);
        loadManager(dailyManager);
        loadManager(webLeaderboardManager);

        loadManager(prepareSessionManager);

        loadManager(commandManager);
        loadManager(placeholderManager);
        loadManager(voteManager);
        loadManager(scheduleManager);
        loadManager(sidebarManager);

        if (!getServer().getOnlineMode()) {
            getLogger()
                    .warning(
                            LogText.formatModuleLog(
                                    "Security",
                                    "OfflineMode",
                                    MessageConfig.codeText(
                                            "championships-core.finish-manager-bootstrap-1")));
        }

        for (org.bukkit.entity.Player player : getServer().getOnlinePlayers())
            gameManager.initializeOnlinePlayer(player);
        if (testSessionManager != null) testSessionManager.recoverOnlineDeveloperStates();
        loadManager(listenerManager);
        List<PlayerNameChangeEvent> queuedNameChanges;
        synchronized (pendingNameChanges) {
            bootstrapReady = true;
            queuedNameChanges = List.copyOf(pendingNameChanges);
            pendingNameChanges.clear();
        }
        HandlerList.unregisterAll(admissionGate);
        queuedNameChanges.forEach(this::handlePlayerNameChange);
        String readyMessage =
                LogText.formatModuleLog(
                        "Bootstrap",
                        MessageConfig.codeText("championships-core.finish-manager-bootstrap-2"),
                        MessageConfig.codeText(
                                "championships-core.finish-manager-bootstrap-3", CCConfig.MODE));
        if (logManager != null) logManager.important(readyMessage);
        else getLogger().log(Level.INFO, readyMessage);
    }

    @Override
    public void onDisable() {
        List<PlayerNameChangeEvent> abandoned;
        synchronized (pendingNameChanges) {
            loaded = false;
            bootstrapReady = false;
            abandoned = List.copyOf(pendingNameChanges);
            pendingNameChanges.clear();
        }
        abandoned.forEach(event -> event.completion().complete(false));
        bootstrapGeneration++;
        if (remoteBingoManager != null) remoteBingoManager.withdrawLobby();
        if (anvilInputMenu != null) anvilInputMenu.close();
        // Plugin shutdown logic
        unloadManager(sidebarManager);
        unloadManager(scheduleManager);
        unloadManager(voteManager);
        unloadManager(placeholderManager);
        unloadManager(webLeaderboardManager);
        unloadManager(dailyManager);
        unloadManager(dailyStatsManager);
        // GameManager owns the Core arena instances and their worlds. Unload it before starting
        // the asynchronous test-session cleanup; otherwise abortAndReset() can still be restoring
        // an arena while clearAreas() disposes the same instance and unloads its world.
        unloadManager(gameManager);
        // Revoke test identities before the remote manager requests departure. Unreleased
        // reservations survive shutdown in the database and block the next Worker admission.
        unloadManager(testSessionManager);
        unloadManager(remoteBingoManager);
        unloadManager(redisManager);
        unloadManager(visibilityManager);
        if (locatorBar != null) locatorBar.close();
        locatorBar = null;
        if (movementAuthority != null) movementAuthority.close();
        if (playerPackets != null) playerPackets.close();
        playerPackets = null;
        unloadManager(prepareSessionManager);
        unloadManager(rankManager);

        unloadManager(listenerManager);
        unloadManager(publicChatMuteManager);
        unloadManager(playerManager);
        unloadManager(teamManager);
        unloadManager(commandManager);

        unloadManager(worldEditManager);
        unloadManager(worldManager);

        unloadManager(configurationManager);
        unloadManager(databaseManager);
        if (glowingEntities != null) glowingEntities.disable();

        if (logManager != null) {
            logManager.important(
                    LogText.formatModuleLog(
                            "Bootstrap",
                            MessageConfig.codeText("championships-core.on-disable-1"),
                            MessageConfig.codeText("championships-core.on-disable-2")));
            logManager.close();
            logManager = null;
        }
        if (instance == this) instance = null;
    }

    private void handlePlayerNameChange(PlayerNameChangeEvent event) {
        synchronized (pendingNameChanges) {
            if (!loaded) {
                event.completion().complete(false);
                return;
            }
            if (!bootstrapReady) {
                pendingNameChanges.add(event);
                return;
            }
        }
        playerManager
                .migrateApprovedName(
                        event.getOldName(), event.getNewName(), event.getReplacementUuid())
                .whenComplete(
                        (migration, failure) -> {
                            if (failure != null) {
                                event.completion().complete(false);
                                getLogger()
                                        .log(
                                                Level.WARNING,
                                                "Approved player name migration failed: "
                                                        + event.getOldName()
                                                        + " -> "
                                                        + event.getNewName(),
                                                failure);
                            } else if (!migration.successful()) {
                                event.completion().complete(false);
                                getLogger()
                                        .warning(
                                                "Approved player name migration failed: "
                                                        + event.getOldName()
                                                        + " -> "
                                                        + event.getNewName()
                                                        + " | "
                                                        + migration.failureReason());
                            } else {
                                event.completion().complete(true);
                            }
                        });
    }

    private void handlePlayerUnknownRemoval(PlayerUnknownRemovalEvent event) {
        if (!bootstrapReady || playerManager == null) {
            event.completion()
                    .completeExceptionally(
                            new IllegalStateException(
                                    "ChampionshipsCore is not ready for player data cleanup"));
            return;
        }
        playerManager
                .removeUnknown(event.getAllowedUuids())
                .whenComplete(
                        (result, failure) -> {
                            if (failure != null) event.completion().completeExceptionally(failure);
                            else event.completion().complete(result);
                        });
    }

    private void handlePlayerIdentityMigration(PlayerIdentityMigrationEvent event) {
        if (!bootstrapReady || playerManager == null) {
            event.completion()
                    .completeExceptionally(
                            new IllegalStateException(
                                    "ChampionshipsCore is not ready for identity maintenance"));
            return;
        }
        playerManager
                .migrateIdentities(event.getPlayers())
                .whenComplete(
                        (changed, failure) -> {
                            if (failure != null) event.completion().completeExceptionally(failure);
                            else event.completion().complete(changed);
                        });
    }

    private void loadManager(@NotNull BaseManager manager) {
        startedManagers.add(manager);
        manager.load();
    }

    private void unloadManager(BaseManager manager) {
        if (manager != null && startedManagers.remove(manager)) {
            manager.unload();
        }
    }

    public @NotNull Path getFolder() {
        return Paths.get(super.getDataFolder().getAbsolutePath());
    }
}
