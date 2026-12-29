package ink.ziip.championshipscore.games.tntrun.runtime;

import ink.ziip.championshipscore.core.game.instance.RoundTasks;
import ink.ziip.championshipscore.games.tntrun.geometry.TNTRunRainPattern;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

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
    private static final int SPAWNS_PER_TICK = 4;
    private static final int DETONATIONS_PER_TICK = 3;
    private final Deque<TNTRunRainPattern.Point> pending = new ArrayDeque<>();
    // Keep the landing decision even if another explosion removes the floor before the next tick.
    private final Map<TNTPrimed, Boolean> rainTnt = new LinkedHashMap<>();
    private final Location scratch = new Location(null, 0, 0, 0);
    private World world;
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
                    private final List<TNTRunRainPattern.Point> order =
                            new java.util.ArrayList<>(origins);

                    @Override
                    public synchronized void run() {
                        if (closed || remaining == 0) return;
                        var points =
                                TNTRunRainPattern.select(
                                        order, bounds, ThreadLocalRandom.current());
                        java.util.Collections.rotate(
                                order, -TNTRunRainPattern.POINTS_PER_TOWER * bounds.size());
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
        if (points.isEmpty()) return;
        if (world == null) world = Bukkit.getWorld(worldName);
        if (world == null) return;
        pending.addAll(points);
        if (tracker == null) tracker = tasks.repeat(GameStageEnum.PROGRESS, 0L, 1L, this::tick);
    }

    private void tick() {
        if (closed || !current.getAsBoolean() || Bukkit.getWorld(world.getName()) != world) {
            close();
            return;
        }
        for (int i = 0; i < SPAWNS_PER_TICK && !pending.isEmpty(); i++) {
            var point = pending.removeFirst();
            var at = new Location(world, point.x(), point.y(), point.z());
            var tnt = (TNTPrimed) world.spawnEntity(at, EntityType.TNT);
            if (closed || !current.getAsBoolean()) {
                tnt.remove();
                return;
            }
            tnt.setFuseTicks(200);
            rainTnt.put(tnt, false);
        }

        int budget = DETONATIONS_PER_TICK;
        var iterator = rainTnt.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            TNTPrimed tnt = entry.getKey();
            if (!tnt.isValid()) {
                iterator.remove();
                continue;
            }
            int fuse = tnt.getFuseTicks();
            if (fuse <= 0 || (!entry.getValue() && !landed.test(tnt.getLocation(scratch))))
                continue;
            if (budget > 0) {
                tnt.setFuseTicks(0);
                budget--;
            } else {
                entry.setValue(true);
                // Vanilla decrements the fuse after the scheduler. One tick would explode now.
                tnt.setFuseTicks(2);
            }
        }

        if (rainTnt.isEmpty() && pending.isEmpty()) {
            tracker.cancel();
            tracker = null;
        }
    }

    @Override
    public void close() {
        closed = true;
        if (generator != null) generator.cancel();
        if (tracker != null) tracker.cancel();
        pending.clear();
        rainTnt.keySet().forEach(TNTPrimed::remove);
        rainTnt.clear();
    }
}
