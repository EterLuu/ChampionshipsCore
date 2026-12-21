package ink.ziip.championshipscore.platform.bukkit.world;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;

import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** A single queue for both games. No global Chunky cancel or pause commands. */
public final class ChunkyGenerationScheduler implements AutoCloseable {
    private record Job(World world, int radius, CompletableFuture<Void> result) {}

    private final Queue<Job> queue = new ArrayDeque<>();
    private final PlatformScheduler tasks;
    private final Plugin plugin;
    private Object api;
    private Class<?> type;
    private Job running;
    private boolean closed;

    public ChunkyGenerationScheduler(Plugin plugin) {
        this.plugin = plugin;
        tasks = new PlatformScheduler(plugin);
        var chunky = plugin.getServer().getPluginManager().getPlugin("Chunky");
        if (chunky == null || !chunky.isEnabled()) return;
        try {
            type =
                    Class.forName(
                            "org.popcraft.chunky.api.ChunkyAPI",
                            true,
                            chunky.getClass().getClassLoader());
            api = plugin.getServer().getServicesManager().load(type);
            if (api != null)
                type.getMethod("onGenerationComplete", Consumer.class)
                        .invoke(
                                api,
                                (Consumer<Object>)
                                        event -> {
                                            try {
                                                String name =
                                                        (String)
                                                                event.getClass()
                                                                        .getMethod("world")
                                                                        .invoke(event);
                                                var reason = reason(event);
                                                if (plugin.isEnabled())
                                                    tasks.runGlobal(
                                                            () -> {
                                                                if (running != null
                                                                        && (running.world
                                                                                        .getName()
                                                                                        .equalsIgnoreCase(
                                                                                                name)
                                                                                || running.world
                                                                                        .getKey()
                                                                                        .asString()
                                                                                        .equalsIgnoreCase(
                                                                                                name))) {
                                                                    if (reason.equals("PAUSED"))
                                                                        return;
                                                                    if (!reason.equals("COMPLETED"))
                                                                        finish(
                                                                                running,
                                                                                new CancellationException(
                                                                                        name + " "
                                                                                                + reason));
                                                                    else {
                                                                        var job = running;
                                                                        job.world
                                                                                .getChunkAtAsync(
                                                                                        0, 0, true)
                                                                                .whenComplete(
                                                                                        (chunk,
                                                                                                error) -> {
                                                                                            if (plugin
                                                                                                    .isEnabled())
                                                                                                tasks
                                                                                                        .runGlobal(
                                                                                                                () ->
                                                                                                                        finish(
                                                                                                                                job,
                                                                                                                                error));
                                                                                        });
                                                                    }
                                                                }
                                                            });
                                            } catch (ReflectiveOperationException failure) {
                                                plugin.getLogger()
                                                        .warning(
                                                                "Invalid Chunky callback: "
                                                                        + failure);
                                            }
                                        });
        } catch (ReflectiveOperationException | LinkageError ex) {
            api = null;
            plugin.getLogger().warning("Chunky unavailable: " + ex);
        }
    }

    private static String reason(Object event) throws ReflectiveOperationException {
        try {
            return event.getClass().getMethod("reason").invoke(event).toString();
        } catch (NoSuchMethodException oldApi) {
            return "COMPLETED";
        }
    }

    public CompletableFuture<Void> submit(World world, int radius) {
        var future = new CompletableFuture<Void>();
        queue.add(new Job(world, radius, future));
        pump();
        return future;
    }

    private void pump() {
        if (closed || running != null || queue.isEmpty()) return;
        // A single center-chunk read during startup must not wait 100 ticks for TPS to settle.
        if (queue.peek().radius > 0 && plugin.getServer().getTPS()[0] < 18.0) {
            tasks.runGlobalLater(this::pump, 100);
            return;
        }
        var job = queue.remove();
        running = job;
        if (job.radius == 0 || api == null) {
            load(job, 0);
            return;
        }
        try {
            if (!Boolean.TRUE.equals(
                    type.getMethod(
                                    "startTask",
                                    String.class,
                                    String.class,
                                    double.class,
                                    double.class,
                                    double.class,
                                    double.class,
                                    String.class)
                            .invoke(
                                    api,
                                    job.world.getName(),
                                    "circle",
                                    0d,
                                    0d,
                                    (double) job.radius,
                                    (double) job.radius,
                                    "concentric")))
                throw new IllegalStateException("Chunky rejected " + job.world.getName());
        } catch (ReflectiveOperationException | RuntimeException failure) {
            finish(job, failure);
        }
    }

    // Serial asynchronous chunk requests are also used to warm the central chunk for radius zero.
    private void load(Job job, long index) {
        if (closed || running != job) return;
        int r = Math.ceilDiv(job.radius, 16), side = 2 * r + 1;
        if (index >= (long) side * side) {
            finish(job, null);
            return;
        }
        if (job.radius > 0 && index % 16 == 0 && plugin.getServer().getTPS()[0] < 18.0) {
            tasks.runGlobalLater(() -> load(job, index), 100);
            return;
        }
        job.world
                .getChunkAtAsync((int) (index % side) - r, (int) (index / side) - r, true)
                .whenComplete(
                        (chunk, error) -> {
                            if (plugin.isEnabled())
                                tasks.runGlobal(
                                        () -> {
                                            if (error != null) finish(job, error);
                                            else load(job, index + 1);
                                        });
                        });
    }

    private void finish(Job job, Throwable error) {
        if (running != job) return;
        running = null;
        if (error != null) job.result.completeExceptionally(error);
        else job.result.complete(null);
        pump();
    }

    public void cancel(World world) {
        queue.removeIf(
                j -> {
                    if (j.world != world) return false;
                    j.result.cancel(false);
                    return true;
                });
        if (running == null || running.world != world) return;
        if (api != null && running.radius > 0)
            try {
                type.getMethod("cancelTask", String.class).invoke(api, world.getName());
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        finish(running, new CancellationException());
    }

    @Override
    public void close() {
        closed = true;
        queue.forEach(j -> j.result.cancel(false));
        queue.clear();
        if (running != null) cancel(running.world);
    }
}
