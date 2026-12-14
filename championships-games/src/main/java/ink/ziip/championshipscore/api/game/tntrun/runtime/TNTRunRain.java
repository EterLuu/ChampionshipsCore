package ink.ziip.championshipscore.api.game.tntrun.runtime;

import ink.ziip.championshipscore.api.game.instance.RoundTasks;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.tntrun.geometry.TNTRunRainPattern;

import org.bukkit.*;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

final class TNTRunRain implements AutoCloseable {

    private final Plugin plugin;
    private final BukkitScheduler scheduler;
    private final RoundTasks tasks;
    private final BooleanSupplier current;
    private final Predicate<Location> landed;
    private final Set<TNTPrimed> rainTnt = new HashSet<>();
    private BukkitTask generator;
    private RoundTasks.Handle tracker;
    private volatile boolean closed;

    TNTRunRain(
            Plugin plugin,
            BukkitScheduler scheduler,
            RoundTasks tasks,
            BooleanSupplier current,
            Predicate<Location> landed) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.tasks = tasks;
        this.current = current;
        this.landed = landed;
    }

    /** The async sampler only receives coordinate snapshots. Paper owns the world and entities. */
    void start(
            String worldName,
            List<TNTRunRainPattern.Point> origins,
            List<TNTRunRainPattern.Bounds> bounds,
            int waves) {
        generator =
                new BukkitRunnable() {
                    private int remaining = waves;

                    @Override
                    public synchronized void run() {
                        if (closed || remaining == 0) return;
                        var points =
                                TNTRunRainPattern.select(
                                        origins, bounds, ThreadLocalRandom.current());
                        try {
                            scheduler.runTask(plugin, () -> commit(worldName, points));
                        } catch (IllegalPluginAccessException stopping) {
                            cancel();
                            return;
                        }
                        if (--remaining == 0) cancel();
                    }
                }.runTaskTimerAsynchronously(plugin, 0L, 20L);
    }

    private void commit(String worldName, List<TNTRunRainPattern.Point> points) {
        if (closed || !current.getAsBoolean()) return;
        World world = Bukkit.getWorld(worldName);
        if (world == null) return;
        for (var point : points) {
            var at = new Location(world, point.x(), point.y(), point.z());
            var tnt = (TNTPrimed) world.spawnEntity(at, EntityType.TNT);
            if (closed || !current.getAsBoolean()) {
                tnt.remove();
                return;
            }
            tnt.setFuseTicks(200);
            rainTnt.add(tnt);
        }
        if (tracker == null && !rainTnt.isEmpty())
            tracker = tasks.repeat(GameStageEnum.PROGRESS, 0L, 1L, this::tick);
    }

    private void tick() {
        Iterator<TNTPrimed> iterator = rainTnt.iterator();
        while (iterator.hasNext()) {
            TNTPrimed currentTnt = iterator.next();
            if (!currentTnt.isValid()) {
                iterator.remove();
                continue;
            }
            Location current = currentTnt.getLocation();
            if (currentTnt.getFuseTicks() > 0 && landed.test(current)) {
                currentTnt.setFuseTicks(0);
            }
        }

        if (rainTnt.isEmpty()) {
            tracker.cancel();
            tracker = null;
        }
    }

    @Override
    public void close() {
        closed = true;
        if (generator != null) generator.cancel();
        if (tracker != null) tracker.cancel();
        rainTnt.forEach(TNTPrimed::remove);
        rainTnt.clear();
    }
}
