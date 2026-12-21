package ink.ziip.championshipscore.core.daily.web;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.daily.stats.DailyStatsManager;
import ink.ziip.championshipscore.core.logging.LogText;

import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/** Optional, periodic publisher of in-memory DAILY leaderboard caches to cc-web. */
public final class WebLeaderboardManager extends BaseManager {
    private static final long MIN_UPLOAD_INTERVAL_SECONDS = 60L;
    private final DailyManager dailyManager;
    private final DailyStatsManager statsManager;
    private BukkitTask task;
    private volatile WebLeaderboardApiClient client;
    private final AtomicBoolean sending = new AtomicBoolean();
    private int consecutiveFailures;
    private long lastUnavailableLogAt;

    public WebLeaderboardManager(
            @NotNull RuntimePlugin plugin,
            @NotNull DailyManager dailyManager,
            @NotNull DailyStatsManager statsManager) {
        super(plugin);
        this.dailyManager = dailyManager;
        this.statsManager = statsManager;
    }

    @Override
    public void load() {
        if (!Boolean.TRUE.equals(CCConfig.WEB_LEADERBOARD_SYNC_ENABLED)) return;
        try {
            long interval =
                    Math.max(
                            MIN_UPLOAD_INTERVAL_SECONDS,
                            CCConfig.WEB_LEADERBOARD_SYNC_INTERVAL_SECONDS);
            client =
                    new WebLeaderboardApiClient(
                            CCConfig.WEB_LEADERBOARD_SYNC_BASE_URL,
                            CCConfig.WEB_LEADERBOARD_SYNC_KEY_ID,
                            CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET,
                            Boolean.TRUE.equals(
                                    CCConfig.WEB_LEADERBOARD_SYNC_ALLOW_INSECURE_PRIVATE_HTTP),
                            CCConfig.WEB_LEADERBOARD_SYNC_CONNECT_TIMEOUT_SECONDS,
                            CCConfig.WEB_LEADERBOARD_SYNC_REQUEST_TIMEOUT_SECONDS);
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::publish, 600L, interval * 20L);
            plugin.getLogger()
                    .info(
                            LogText.formatModuleLog(
                                    "WebLeaderboard",
                                    MessageConfig.logText("logs.transport.leaderboard.sync-tag"),
                                    MessageConfig.logText(
                                            "logs.transport.leaderboard.enabled", interval)));
        } catch (Exception exception) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "WebLeaderboard",
                                    MessageConfig.logText("logs.transport.leaderboard.config-tag"),
                                    MessageConfig.logText(
                                            "logs.transport.leaderboard.invalid-config")),
                            exception);
        }
    }

    @Override
    public void unload() {
        if (task != null) task.cancel();
        task = null;
        if (client != null) client.close();
        client = null;
        consecutiveFailures = 0;
    }

    private void publish() {
        WebLeaderboardApiClient current = client;
        if (!plugin.isEnabled() || current == null) return;
        WebLeaderboardSnapshot snapshot =
                WebLeaderboardSnapshot.from(dailyManager, statsManager.snapshot());
        if (snapshot.games().isEmpty()) return;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> send(current, snapshot));
    }

    private void send(WebLeaderboardApiClient current, @NotNull WebLeaderboardSnapshot snapshot) {
        if (!plugin.isEnabled() || current != client || !sending.compareAndSet(false, true)) return;
        try {
            current.submit(snapshot);
            if (current != client) return;
            if (consecutiveFailures != 0) {
                plugin.getLogger()
                        .info(
                                LogText.formatModuleLog(
                                        "WebLeaderboard",
                                        MessageConfig.logText(
                                                "logs.transport.leaderboard.recovery-tag"),
                                        MessageConfig.logText(
                                                "logs.transport.leaderboard.recovered")));
            }
            consecutiveFailures = 0;
        } catch (Exception exception) {
            if (current == client) logFailure(exception);
        } finally {
            sending.set(false);
        }
    }

    private void logFailure(@NotNull Exception failure) {
        consecutiveFailures++;
        if (!isUnavailable(failure)) {
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            LogText.formatModuleLog(
                                    "WebLeaderboard",
                                    MessageConfig.logText("logs.transport.leaderboard.sync-tag"),
                                    MessageConfig.logText(
                                            "logs.transport.leaderboard.sync-failed",
                                            consecutiveFailures)),
                            failure);
            return;
        }
        long now = System.currentTimeMillis();
        if (consecutiveFailures == 1 || now - lastUnavailableLogAt >= 60_000L) {
            lastUnavailableLogAt = now;
            plugin.getLogger()
                    .warning(
                            LogText.formatModuleLog(
                                    "WebLeaderboard",
                                    MessageConfig.logText("logs.transport.leaderboard.sync-tag"),
                                    MessageConfig.logText(
                                            "logs.transport.leaderboard.web-unavailable",
                                            consecutiveFailures)));
        }
    }

    private static boolean isUnavailable(@NotNull Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof java.io.IOException
                    || current instanceof RuntimeException runtime
                            && runtime.getMessage() != null
                            && runtime.getMessage().startsWith("Leaderboard API returned HTTP 5")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
