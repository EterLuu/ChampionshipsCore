package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * Resets Folia's single natural-world slot between matches.
 *
 * <p>Folia does not support runtime world creation or unloading. Once every player has left this
 * backend, the coordinator writes a durable handoff marker and shuts Folia down. The container's
 * supervisor waits for Java to exit, atomically moves the old level out of the startup path, and
 * starts Folia again against a fresh or pre-warmed level. The supervisor owns retention. Only
 * legacy supervisors leave retirement cleanup to the replacement process.
 */
final class WorkerWorldResetCoordinator {
    private static final long PLAYER_CHECK_PERIOD_TICKS = 20L;

    private final Plugin plugin;
    private final WorkerWorldRetirement retirement;
    private final PlatformScheduler scheduler;
    private volatile Path prepared;
    private final AtomicBoolean resetRequested = new AtomicBoolean();
    private final AtomicBoolean preparing = new AtomicBoolean();
    private final ScheduledTask playerCheckTask;

    WorkerWorldResetCoordinator(Plugin plugin, WorkerConfig config) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(config, "config");
        this.retirement = new WorkerWorldRetirement(resolveWorldRoot(plugin, config));
        this.scheduler = new PlatformScheduler(plugin);
        this.playerCheckTask =
                scheduler.runGlobalTimer(
                        this::shutdownWhenEmpty,
                        PLAYER_CHECK_PERIOD_TICKS,
                        PLAYER_CHECK_PERIOD_TICKS);
        var logger = plugin.getLogger();
        if (System.getenv("CC_BINGO_RETIRED_KEEP") == null)
            scheduler.runAsync(() -> retirement.clean(logger));
    }

    void close() {
        playerCheckTask.cancel();
    }

    void request() {
        if (!resetRequested.compareAndSet(false, true)) return;
        plugin.getLogger()
                .info("Bingo world reset queued; waiting for all players to reach the lobby");
    }

    private void shutdownWhenEmpty() {
        if (!resetRequested.get() || !plugin.getServer().getOnlinePlayers().isEmpty()) return;
        if (prepared != null) {
            close();
            plugin.getLogger()
                    .info(
                            "All Bingo players have left; reset handoff prepared for "
                                    + prepared.getFileName()
                                    + "; shutting down Folia");
            plugin.getServer().shutdown();
            return;
        }
        if (!preparing.compareAndSet(false, true)) return;
        var logger = plugin.getLogger();
        scheduler.runAsync(
                () -> {
                    try {
                        prepared = retirement.prepare();
                    } catch (IOException | RuntimeException failure) {
                        preparing.set(false);
                        logger.log(
                                Level.SEVERE,
                                "Unable to prepare Bingo world reset marker; Folia will remain"
                                        + " online",
                                failure);
                    }
                });
    }

    private static Path resolveWorldRoot(Plugin plugin, WorkerConfig config) {
        Path container =
                plugin.getServer().getWorldContainer().toPath().toAbsolutePath().normalize();
        Path root = container.resolve(config.overworld()).normalize();
        if (!container.equals(root.getParent())
                || !root.getFileName().toString().equals(config.overworld())) {
            throw new IllegalArgumentException("Unsafe Bingo world root: " + root);
        }
        List<String> names = List.of(config.overworld(), config.nether(), config.end());
        for (String name : names) {
            World world = plugin.getServer().getWorld(name);
            if (world == null)
                throw new IllegalArgumentException("Bingo world is not loaded: " + name);
            Path dimension = world.getWorldPath().toAbsolutePath().normalize();
            if (!dimension.startsWith(root)) {
                throw new IllegalArgumentException(
                        "Bingo dimension is outside its world root: " + dimension);
            }
        }
        return root;
    }
}
