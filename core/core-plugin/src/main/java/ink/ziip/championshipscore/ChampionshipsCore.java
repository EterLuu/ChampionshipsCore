package ink.ziip.championshipscore;

import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.chat.PublicChatMuteManager;
import ink.ziip.championshipscore.core.command.CommandManager;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.PluginLayoutMigrator;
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
import ink.ziip.championshipscore.core.listener.BootstrapAdmissionGate;
import ink.ziip.championshipscore.core.listener.FormalTickGuard;
import ink.ziip.championshipscore.core.listener.ListenerManager;
import ink.ziip.championshipscore.core.logging.CCLogManager;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.core.presentation.sidebar.CoreSidebarManager;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.core.redis.RedisManager;
import ink.ziip.championshipscore.core.schedule.FormalMapAudit;
import ink.ziip.championshipscore.core.schedule.ScheduleManager;
import ink.ziip.championshipscore.core.test.TestSessionManager;
import ink.ziip.championshipscore.core.util.glow.GlowingEntities;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.core.vote.VoteManager;
import ink.ziip.championshipscore.core.vote.VotePoolStore;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.games.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldManager;
import ink.ziip.championshipscore.platform.bukkit.anticheat.VulcanBotExemptionBridge;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.player.ScopedLocatorBar;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.spi.player.event.PlayerIdentityMigrationEvent;
import ink.ziip.championshipscore.spi.player.event.PlayerNameChangeEvent;
import ink.ziip.championshipscore.spi.player.event.PlayerUnknownRemovalEvent;

import lombok.AccessLevel;
import lombok.Getter;

import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

@Getter
public final class ChampionshipsCore extends RuntimePlugin {
    @Getter private static volatile ChampionshipsCore instance;
    private volatile boolean loaded;

    @Getter(AccessLevel.NONE)
    private CoreServices services;

    @Getter(AccessLevel.NONE)
    private VulcanBotExemptionBridge vulcanBotExemption;

    private volatile long bootstrapGeneration;
    private volatile boolean bootstrapReady;

    @Getter(AccessLevel.NONE)
    private final BootstrapAdmissionGate admissionGate =
            new BootstrapAdmissionGate(() -> bootstrapReady || !isEnabled());

    private final List<PlayerNameChangeEvent> pendingNameChanges = new ArrayList<>();

    @Override
    public void onEnable() {
        long startNanos = System.nanoTime();
        try {
            PluginLayoutMigrator.migrate(getFolder());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException("Cannot migrate plugin data", e);
        }
        long generation = ++bootstrapGeneration;
        loaded = false;
        bootstrapReady = false;
        instance = this;
        Bukkit.getPluginManager().registerEvents(admissionGate, this);
        Bukkit.getPluginManager().registerEvents(new FormalTickGuard(this), this);
        ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel.register(this);
        ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel.registerBotState(
                this);
        vulcanBotExemption =
                new VulcanBotExemptionBridge(
                        this, player -> isPreJoinedOrConfirmedBot(player.getUniqueId()));
        vulcanBotExemption.register();
        Bukkit.getPluginManager()
                .registerEvents(
                        new ink.ziip.championshipscore.platform.bukkit.gui.GuiMenuListener(
                                getLogger()),
                        this);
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
        services = new CoreServices(this);
        services.installLogging();

        java.util.List<String> missingDependencies =
                java.util.stream.Stream.of("packetevents", "PlaceholderAPI", "FastAsyncWorldEdit")
                        .filter(name -> Bukkit.getPluginManager().getPlugin(name) == null)
                        .toList();
        if (!missingDependencies.isEmpty()) {
            loaded = false;
            String message =
                    LogText.formatModuleLog(
                            "Bootstrap",
                            MessageConfig.logText("logs.bootstrap.dependency-tag"),
                            MessageConfig.logText(
                                    "logs.bootstrap.missing-plugin",
                                    String.join(", ", missingDependencies)));
            if (getLogManager() != null) getLogManager().important(message);
            else getLogger().severe(message);
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        try {
            var database = services.begin();
            // Map restoration needs isLoaded() during activation. Publish only fully constructed
            // managers to external plugins, independently of the later admission barrier.
            if (generation != bootstrapGeneration || !isEnabled()) return;
            loaded = true;
            database.whenComplete(
                    (ignored, failure) ->
                            scheduleBootstrap(
                                    generation,
                                    failure,
                                    "logs.bootstrap.database-failed",
                                    () -> finishManagerBootstrap(generation, startNanos)));
        } catch (RuntimeException failure) {
            failBootstrap("logs.bootstrap.construction-failed", failure);
        }
    }

    private boolean currentBootstrap(long generation) {
        return generation == bootstrapGeneration && loaded && isEnabled();
    }

    private void scheduleBootstrap(
            long generation, Throwable failure, String failureKey, Runnable action) {
        if (!currentBootstrap(generation)) return;
        try {
            getServer()
                    .getScheduler()
                    .runTask(
                            this,
                            () -> {
                                if (!currentBootstrap(generation)) return;
                                if (failure != null) {
                                    failBootstrap(failureKey, failure);
                                    return;
                                }
                                try {
                                    action.run();
                                } catch (RuntimeException error) {
                                    failBootstrap("logs.bootstrap.activation-failed", error);
                                }
                            });
        } catch (RuntimeException rejected) {
            if (currentBootstrap(generation))
                getLogger()
                        .log(
                                Level.SEVERE,
                                bootstrapError("logs.bootstrap.schedule-failed"),
                                rejected);
        }
    }

    private String bootstrapError(String key) {
        return LogText.formatModuleLog(
                "Bootstrap",
                MessageConfig.logText("logs.bootstrap.startup-tag"),
                MessageConfig.logText(key));
    }

    private void failBootstrap(String key, Throwable failure) {
        loaded = false;
        getLogger().log(Level.SEVERE, bootstrapError(key), failure);
        Bukkit.getPluginManager().disablePlugin(this);
    }

    void finishManagerBootstrap(long generation, long startNanos) {
        services.activate();
        if (!currentBootstrap(generation)) return;
        services.awaitStartupReadiness()
                .whenComplete(
                        (ignored, failure) ->
                                scheduleBootstrap(
                                        generation,
                                        failure,
                                        "logs.bootstrap.activation-failed",
                                        () -> completeBootstrap(generation, startNanos)));
    }

    private void completeBootstrap(long generation, long startNanos) {
        if (!currentBootstrap(generation) || bootstrapReady) return;
        List<PlayerNameChangeEvent> queuedNameChanges;
        synchronized (pendingNameChanges) {
            bootstrapReady = true;
            queuedNameChanges = List.copyOf(pendingNameChanges);
            pendingNameChanges.clear();
        }
        HandlerList.unregisterAll(admissionGate);
        FormalMapAudit.run(this);
        queuedNameChanges.forEach(this::handlePlayerNameChange);
        String readyMessage =
                LogText.formatModuleLog(
                        "Bootstrap",
                        MessageConfig.logText("logs.bootstrap.startup-tag"),
                        MessageConfig.logText(
                                "logs.bootstrap.ready",
                                CCConfig.MODE,
                                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)));
        if (getLogManager() != null) getLogManager().important(readyMessage);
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
        clearAllFormalBotSessions();
        if (vulcanBotExemption != null) {
            vulcanBotExemption.close();
            vulcanBotExemption = null;
        }
        if (services != null) services.close();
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
        getPlayerManager()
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
        if (!bootstrapReady || getPlayerManager() == null) {
            event.completion()
                    .completeExceptionally(
                            new IllegalStateException(
                                    "ChampionshipsCore is not ready for player data cleanup"));
            return;
        }
        getPlayerManager()
                .removeUnknown(event.getAllowedUuids())
                .whenComplete(
                        (result, failure) -> {
                            if (failure != null) event.completion().completeExceptionally(failure);
                            else event.completion().complete(result);
                        });
    }

    private void handlePlayerIdentityMigration(PlayerIdentityMigrationEvent event) {
        if (!bootstrapReady || getPlayerManager() == null) {
            event.completion()
                    .completeExceptionally(
                            new IllegalStateException(
                                    "ChampionshipsCore is not ready for identity maintenance"));
            return;
        }
        getPlayerManager()
                .migrateIdentities(event.getPlayers())
                .whenComplete(
                        (changed, failure) -> {
                            if (failure != null) event.completion().completeExceptionally(failure);
                            else event.completion().complete(changed);
                        });
    }

    public MovementAuthority getMovementAuthority() {
        return services == null ? null : services.getMovementAuthority();
    }

    public TeamManager getTeamManager() {
        return services == null ? null : services.getTeamManager();
    }

    public PlayerManager getPlayerManager() {
        return services == null ? null : services.getPlayerManager();
    }

    public EventStateStore getEventStateStore() {
        return services == null ? null : services.getEventStateStore();
    }

    @Override
    public VotePoolStore getVotePoolStore() {
        return services == null ? null : services.getVotePoolStore();
    }

    @Override
    public PublicChatMuteManager getPublicChatMuteManager() {
        return services == null ? null : services.getPublicChatMuteManager();
    }

    public ListenerManager getListenerManager() {
        return services == null ? null : services.getListenerManager();
    }

    public ConfigurationManager getConfigurationManager() {
        return services == null ? null : services.getConfigurationManager();
    }

    public DatabaseManager getDatabaseManager() {
        return services == null ? null : services.getDatabaseManager();
    }

    public RedisManager getRedisManager() {
        return services == null ? null : services.getRedisManager();
    }

    public CommandManager getCommandManager() {
        return services == null ? null : services.getCommandManager();
    }

    public WorldEditManager getWorldEditManager() {
        return services == null ? null : services.getWorldEditManager();
    }

    public GameManager getGameManager() {
        return services == null ? null : services.getGameManager();
    }

    public TestSessionManager getTestSessionManager() {
        return services == null ? null : services.getTestSessionManager();
    }

    public PlayerVisibilityManager getVisibilityManager() {
        return services == null ? null : services.getVisibilityManager();
    }

    public ScopedLocatorBar getLocatorBar() {
        return services == null ? null : services.getLocatorBar();
    }

    public SpectatorProtocolGateway getPlayerPackets() {
        return services == null ? null : services.getPlayerPackets();
    }

    public RemoteWorldManager getRemoteWorldManager() {
        return services == null ? null : services.getRemoteWorldManager();
    }

    public RankManager getRankManager() {
        return services == null ? null : services.getRankManager();
    }

    public WorldManager getWorldManager() {
        return services == null ? null : services.getWorldManager();
    }

    public GlowingEntities getGlowingEntities() {
        return services == null ? null : services.getGlowingEntities();
    }

    public PlaceholderManager getPlaceholderManager() {
        return services == null ? null : services.getPlaceholderManager();
    }

    public VoteManager getVoteManager() {
        return services == null ? null : services.getVoteManager();
    }

    public ScheduleManager getScheduleManager() {
        return services == null ? null : services.getScheduleManager();
    }

    public PrepareSessionManager getPrepareSessionManager() {
        return services == null ? null : services.getPrepareSessionManager();
    }

    public AnvilInputMenu getAnvilInputMenu() {
        return services == null ? null : services.getAnvilInputMenu();
    }

    public CoreSidebarManager getSidebarManager() {
        return services == null ? null : services.getSidebarManager();
    }

    public DailyManager getDailyManager() {
        return services == null ? null : services.getDailyManager();
    }

    public DailyStatsManager getDailyStatsManager() {
        return services == null ? null : services.getDailyStatsManager();
    }

    public WebLeaderboardManager getWebLeaderboardManager() {
        return services == null ? null : services.getWebLeaderboardManager();
    }

    public CCLogManager getLogManager() {
        return services == null ? null : services.getLogManager();
    }

    public @NotNull Path getFolder() {
        return Paths.get(super.getDataFolder().getAbsolutePath());
    }
}
