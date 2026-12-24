package ink.ziip.championshipscore.core.command.admin;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.schedule.FormalMapAudit;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public class AdminReloadSubCommand extends BaseSubCommand {
    private static final AtomicBoolean RELOAD_IN_PROGRESS = new AtomicBoolean();

    public AdminReloadSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "reload",
                MessageConfig.codeText("admin.command.reload.description"),
                "/cc admin reload --confirm");
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("minehunt")) {
            if (!RELOAD_IN_PROGRESS.compareAndSet(false, true)) {
                CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_RELOAD_ALREADY_RUNNING);
                return true;
            }
            try {
                var games = plugin.getConfigurationManager().getGamesConfig();
                games.reloadMineHuntWorlds();
                var manager =
                        plugin.getGameManager()
                                .getAreaManager(
                                        ink.ziip.championshipscore.spi.game.GameTypeEnum.MineHunt);
                if (manager != null) manager.refreshMapInstances("minehunt");
                CoreMessages.sendAdminSuccess(
                        sender, MessageConfig.codeText("games.MineHunt.reloaded"));
            } catch (Exception failure) {
                plugin.getLogger()
                        .log(
                                java.util.logging.Level.WARNING,
                                "Invalid MineHunt world settings",
                                failure);
                CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_RELOAD_CONFIG_FAILED);
            } finally {
                RELOAD_IN_PROGRESS.set(false);
            }
            return true;
        }
        if (args.length != 1 || !args[0].equalsIgnoreCase("--confirm")) {
            sendUsage(sender);
            return true;
        }

        if (plugin.getPrepareSessionManager().hasActiveSessions()) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_RELOAD_PREPARE_ACTIVE);
            return true;
        }
        if (!RELOAD_IN_PROGRESS.compareAndSet(false, true)) {
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_RELOAD_ALREADY_RUNNING);
            return true;
        }
        var tests = plugin.getTestSessionManager();
        if (tests != null && (tests.activeSession() != null || tests.isCleaningUp())) {
            tests.closeActiveSessionAsync()
                    .whenComplete(
                            (ignored, failure) -> {
                                Runnable continuation =
                                        () -> {
                                            if (failure != null) {
                                                RELOAD_IN_PROGRESS.set(false);
                                                CoreMessages.sendAdminError(
                                                        sender,
                                                        AdminMessages.ADMIN_RELOAD_RESET_FAILED);
                                                plugin.getLogger()
                                                        .log(
                                                                java.util.logging.Level.WARNING,
                                                                "Test cleanup blocked configuration"
                                                                        + " reload",
                                                                failure);
                                            } else beginReload(plugin, sender);
                                        };
                                if (org.bukkit.Bukkit.isPrimaryThread()) continuation.run();
                                else if (plugin.isEnabled())
                                    plugin.getServer().getScheduler().runTask(plugin, continuation);
                            });
        } else beginReload(plugin, sender);
        return true;
    }

    private static void beginReload(RuntimePlugin plugin, CommandSender sender) {
        Set<GameTypeEnum> previouslyEnabled = plugin.getGameManager().enabledGamesSnapshot();
        RestartSensitiveConfig previousSensitive = RestartSensitiveConfig.capture(plugin);
        plugin.getScheduleManager().unload();
        if (!plugin.getConfigurationManager().reload()) {
            plugin.getScheduleManager().load();
            RELOAD_IN_PROGRESS.set(false);
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_RELOAD_CONFIG_FAILED);
            return;
        }
        List<String> restartRequired = previousSensitive.changedPaths(plugin);
        CoreMessages.sendAdminSuccess(sender, AdminMessages.ADMIN_RELOAD_READ_DONE);
        plugin.getGameManager()
                .hotReload(previouslyEnabled)
                .whenComplete(
                        (report, failure) ->
                                continueReload(
                                        plugin,
                                        () ->
                                                finishReload(
                                                        plugin,
                                                        sender,
                                                        report,
                                                        failure,
                                                        restartRequired)));
    }

    /** Plugin shutdown invalidates queued reload feedback as well as the game reconciliation. */
    private static void continueReload(RuntimePlugin plugin, Runnable action) {
        if (!plugin.isEnabled()) {
            RELOAD_IN_PROGRESS.set(false);
            return;
        }
        try {
            plugin.getServer()
                    .getScheduler()
                    .runTask(
                            plugin,
                            () -> {
                                if (!plugin.isEnabled()) {
                                    RELOAD_IN_PROGRESS.set(false);
                                    return;
                                }
                                action.run();
                            });
        } catch (RuntimeException failure) {
            RELOAD_IN_PROGRESS.set(false);
            if (plugin.isEnabled())
                plugin.getLogger()
                        .log(
                                java.util.logging.Level.SEVERE,
                                "Unable to resume configuration hot reload",
                                failure);
        }
    }

    private static void finishReload(
            @NotNull RuntimePlugin plugin,
            @NotNull CommandSender sender,
            @Nullable GameManager.ReloadReport report,
            @Nullable Throwable failure,
            @NotNull List<String> restartRequired) {
        if (failure != null || report == null) {
            plugin.getScheduleManager().load();
            refreshBallot(plugin);
            RELOAD_IN_PROGRESS.set(false);
            CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_RELOAD_RESET_FAILED);
            plugin.getLogger()
                    .log(
                            java.util.logging.Level.SEVERE,
                            "Configuration hot reload failed",
                            failure);
            return;
        }
        plugin.getGameManager()
                .bingo()
                .reloadContentConfiguration()
                .whenComplete(
                        (bingoReady, bingoFailure) ->
                                continueReload(
                                        plugin,
                                        () ->
                                                completeReload(
                                                        plugin,
                                                        sender,
                                                        report,
                                                        restartRequired,
                                                        bingoFailure == null
                                                                && Boolean.TRUE.equals(
                                                                        bingoReady))));
    }

    private static void completeReload(
            @NotNull RuntimePlugin plugin,
            @NotNull CommandSender sender,
            @NotNull GameManager.ReloadReport report,
            @NotNull List<String> restartRequired,
            boolean bingoReady) {
        try {
            plugin.getDailyManager().reloadConfiguration();
            plugin.getVisibilityManager().reconcileAll();
            plugin.getSidebarManager().reload();
            plugin.getSidebarManager().invalidateAll();
            FormalMapAudit.run(plugin);
            plugin.getScheduleManager().load();
            refreshBallot(plugin);
            String restartNotice =
                    restartRequired.isEmpty()
                            ? ""
                            : AdminMessages.ADMIN_RELOAD_RESTART_REQUIRED.replace(
                                    "%items%", String.join(",", restartRequired));
            String resetFailure =
                    report.failedResets() == 0
                            ? ""
                            : AdminMessages.ADMIN_RELOAD_RESET_FAILURES.replace(
                                    "%count%", String.valueOf(report.failedResets()));
            String bingoFailure = bingoReady ? "" : AdminMessages.ADMIN_RELOAD_BINGO_FAILURE;
            String configFailure =
                    report.failedConfigurations() == 0
                            ? ""
                            : AdminMessages.ADMIN_RELOAD_CONFIG_FAILURES.replace(
                                    "%count%", String.valueOf(report.failedConfigurations()));
            CoreMessages.sendAdminSuccess(
                    sender,
                    AdminMessages.ADMIN_RELOAD_COMPLETED
                            .replace("%reused%", String.valueOf(report.reusedInstances()))
                            .replace("%reloaded%", String.valueOf(report.reloadedConfigurations()))
                            .replace("%configFailure%", configFailure)
                            .replace("%reset%", String.valueOf(report.resetInstances()))
                            .replace("%resetFailure%", resetFailure)
                            .replace("%enabled%", String.valueOf(report.enabledManagers()))
                            .replace("%disabled%", String.valueOf(report.disabledManagers()))
                            .replace(
                                    "%remote%",
                                    report.remoteMatchesStopped() == 0
                                            ? ""
                                            : AdminMessages.ADMIN_RELOAD_REMOTE_STOPPED.replace(
                                                    "%count%",
                                                    String.valueOf(report.remoteMatchesStopped())))
                            .replace("%bingoFailure%", bingoFailure)
                            .replace("%restartNotice%", restartNotice));
        } finally {
            RELOAD_IN_PROGRESS.set(false);
        }
    }

    /** Enabled games, map pools and slot capacity may all have changed under a running vote. */
    private static void refreshBallot(RuntimePlugin plugin) {
        var votes = plugin.getVoteManager();
        if (votes != null) votes.ballotInputsChanged();
    }

    private record DatabaseSettings(
            String type,
            String address,
            int port,
            int poolSize,
            String name,
            String username,
            String password,
            String file,
            String schema,
            String sslMode,
            String certificate,
            int connectTimeout,
            int socketTimeout) {
        static DatabaseSettings capture() {
            return new DatabaseSettings(
                    CCConfig.DATABASE_TYPE,
                    CCConfig.DATABASE_ADDRESS,
                    CCConfig.DATABASE_PORT,
                    CCConfig.DATABASE_POOL_SIZE,
                    CCConfig.DATABASE_NAME,
                    CCConfig.DATABASE_USERNAME,
                    CCConfig.DATABASE_PASSWORD,
                    CCConfig.DATABASE_SQLITE_FILE,
                    CCConfig.DATABASE_SCHEMA,
                    CCConfig.DATABASE_SSL_MODE,
                    CCConfig.DATABASE_SSL_ROOT_CERT,
                    CCConfig.DATABASE_CONNECT_TIMEOUT_SECONDS,
                    CCConfig.DATABASE_SOCKET_TIMEOUT_SECONDS);
        }
    }

    /**
     * Values whose owning resource is constructed once and therefore cannot be swapped by reload.
     */
    private record RestartSensitiveConfig(
            DatabaseSettings database,
            Boolean redisEnabled,
            String redisInstanceId,
            String redisUri,
            String redisNamespace,
            String redisGroupPrefix,
            long redisStreamLength,
            long redisBlockTimeout,
            long redisReclaimIdle,
            int redisMaxDeliveries,
            long redisReconciliationSeconds,
            String bingoExecutionMode,
            String mineHuntExecutionMode,
            String worldWorkerId,
            String worldWorkerServer,
            String worldProxyChannel,
            int aceRaceCopies,
            int parkourWarriorCopies) {

        static RestartSensitiveConfig capture(RuntimePlugin plugin) {
            return new RestartSensitiveConfig(
                    DatabaseSettings.capture(),
                    CCConfig.REDIS_ENABLED,
                    CCConfig.REDIS_INSTANCE_ID,
                    CCConfig.REDIS_URI,
                    CCConfig.REDIS_NAMESPACE,
                    CCConfig.REDIS_CONSUMER_GROUP_PREFIX,
                    CCConfig.REDIS_STREAM_MAX_LENGTH,
                    CCConfig.REDIS_BLOCK_TIMEOUT_MILLIS,
                    CCConfig.REDIS_RECLAIM_IDLE_MILLIS,
                    CCConfig.REDIS_MAX_DELIVERIES,
                    CCConfig.REDIS_RECONCILIATION_SECONDS,
                    CCConfig.BINGO_EXECUTION_MODE,
                    CCConfig.MINEHUNT_EXECUTION_MODE,
                    CCConfig.WORLD_WORKER_ID,
                    CCConfig.WORLD_WORKER_SERVER,
                    CCConfig.WORLD_PROXY_CHANNEL,
                    plugin.getConfigurationManager()
                            .getCCConfig()
                            .dailyGame(ink.ziip.championshipscore.spi.game.GameTypeEnum.AceRace)
                            .concurrentInstances(),
                    plugin.getConfigurationManager()
                            .getCCConfig()
                            .dailyGame(
                                    ink.ziip.championshipscore.spi.game.GameTypeEnum.ParkourWarrior)
                            .concurrentInstances());
        }

        List<String> changedPaths(RuntimePlugin plugin) {
            List<String> changed = new ArrayList<>();
            if (!database.equals(DatabaseSettings.capture())) changed.add("database.*");
            if (!Objects.equals(redisEnabled, CCConfig.REDIS_ENABLED)
                    || !Objects.equals(redisInstanceId, CCConfig.REDIS_INSTANCE_ID)
                    || !Objects.equals(redisUri, CCConfig.REDIS_URI)
                    || !Objects.equals(redisNamespace, CCConfig.REDIS_NAMESPACE)
                    || !Objects.equals(redisGroupPrefix, CCConfig.REDIS_CONSUMER_GROUP_PREFIX)
                    || redisStreamLength != CCConfig.REDIS_STREAM_MAX_LENGTH
                    || redisBlockTimeout != CCConfig.REDIS_BLOCK_TIMEOUT_MILLIS
                    || redisReclaimIdle != CCConfig.REDIS_RECLAIM_IDLE_MILLIS
                    || redisMaxDeliveries != CCConfig.REDIS_MAX_DELIVERIES
                    || redisReconciliationSeconds != CCConfig.REDIS_RECONCILIATION_SECONDS)
                changed.add("redis.*");
            if (!Objects.equals(mineHuntExecutionMode, CCConfig.MINEHUNT_EXECUTION_MODE)
                    || !Objects.equals(bingoExecutionMode, CCConfig.BINGO_EXECUTION_MODE)
                    || !Objects.equals(worldWorkerId, CCConfig.WORLD_WORKER_ID)
                    || !Objects.equals(worldWorkerServer, CCConfig.WORLD_WORKER_SERVER)
                    || !Objects.equals(worldProxyChannel, CCConfig.WORLD_PROXY_CHANNEL))
                changed.add("world-games.execution/worker/proxy");
            if (aceRaceCopies
                    != plugin.getConfigurationManager()
                            .getCCConfig()
                            .dailyGame(ink.ziip.championshipscore.spi.game.GameTypeEnum.AceRace)
                            .concurrentInstances())
                changed.add("daily.AceRace.concurrent-instances");
            if (parkourWarriorCopies
                    != plugin.getConfigurationManager()
                            .getCCConfig()
                            .dailyGame(
                                    ink.ziip.championshipscore.spi.game.GameTypeEnum.ParkourWarrior)
                            .concurrentInstances())
                changed.add("daily.ParkourWarrior.concurrent-instances");

            return List.copyOf(changed);
        }
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) return complete(List.of("--confirm", "minehunt"), args[0]);
        return Collections.emptyList();
    }
}
