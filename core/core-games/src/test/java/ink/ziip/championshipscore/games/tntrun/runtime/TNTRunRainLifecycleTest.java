package ink.ziip.championshipscore.games.tntrun.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.scheduler.*;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class TNTRunRainLifecycleTest {
    @Test
    void asyncWaveUsesOnlySnapshotsAndStoppedWaveCannotSpawnEntities() throws Exception {
        try (var f = new Fixture()) {
            f.start();
            f.async();
            assertEquals(1, f.commits.size());
            f.stop();
            f.commits.getFirst().run();
            assertEquals(0, f.spawned);
        }
    }

    @Test
    void oneTrackerOwnsAllEntitiesAndStopCancelsAndRemovesTheWholeWave() throws Exception {
        try (var f = new Fixture()) {
            f.start();
            f.async();
            f.commits.getFirst().run();
            assertEquals(0, f.spawned);
            f.trackers.getFirst().run();
            assertEquals(4, f.spawned);
            f.trackers.getFirst().run();
            assertEquals(6, f.spawned);
            assertEquals(1, f.trackers.size());
            f.async();
            f.commits.getLast().run();
            for (int i = 0; i < 3; i++) f.trackers.getFirst().run();
            assertEquals(12, f.spawned);
            assertEquals(1, f.trackers.size());
            f.trackers.getFirst().run();
            f.stop();
            assertEquals(12, f.removed);
            f.trackers.getFirst().run();
            assertEquals(12, f.removed);
        }
    }

    @Test
    void supersededRainCannotCommitIntoTheReplacementWave() throws Exception {
        try (var f = new Fixture()) {
            f.start();
            f.async();
            Runnable old = f.commits.getFirst();
            f.start();
            f.async();
            old.run();
            assertEquals(0, f.spawned);
            f.commits.getLast().run();
            f.trackers.getFirst().run();
            assertEquals(4, f.spawned);
        }
    }

    @Test
    void replacedWaveRetiresEntitiesAndQueuedTrackerCannotActOnANewWave() throws Exception {
        try (var f = new Fixture()) {
            f.start();
            f.async();
            f.commits.getFirst().run();
            f.trackers.getFirst().run();
            f.start();
            assertEquals(4, f.removed);
            f.async();
            f.commits.getLast().run();
            f.trackers.getFirst().run();
            assertEquals(4, f.removed);
            assertEquals(4, f.spawned);
            f.trackers.getLast().run();
            f.stop();
            assertEquals(8, f.removed);
        }
    }

    @Test
    void simultaneousLandingsDrainThreeAtATimeEvenAfterFloorDisappears() throws Exception {
        try (var f = new Fixture()) {
            f.start();
            f.async();
            f.commits.getFirst().run();
            var tick = f.trackers.getFirst();
            for (int i = 0; i < 3; i++) tick.run();
            assertEquals(6, f.spawned);
            f.area.floor = proxy(Block.class, (p, m, a) -> null);
            for (int i = 1; i <= 2; i++) {
                tick.run();
                assertEquals(i * 3, f.detonated);
                f.area.floor = null;
            }
            assertEquals(1, f.locations.size());
        }
    }

    private static final class Area extends TNTRunSession {
        Block floor;

        Area() {
            super(null);
        }

        @Override
        public Block getBlockUnderLocation(Location location, double bias) {
            return floor;
        }

        @Override
        public boolean inside(Location location) {
            return true;
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Object previous = field(Bukkit.class, "server").get(null);
        final Area area = InstanceFixture.isolated(Area.class);
        final List<Runnable> commits = new ArrayList<>(), trackers = new ArrayList<>();
        Runnable generator;
        boolean asynchronous;
        int spawned, removed, detonated;
        final Set<Location> locations = Collections.newSetFromMap(new IdentityHashMap<>());

        Fixture() throws Exception {
            World world =
                    proxy(
                            World.class,
                            (p, m, a) -> {
                                assertFalse(asynchronous, "async planning must not access World");
                                return switch (m.getName()) {
                                    case "getName" -> "fixture";
                                    case "spawnEntity" -> {
                                        spawned++;
                                        int[] fuse = {0};
                                        Location location = ((Location) a[0]).clone();
                                        yield proxy(
                                                TNTPrimed.class,
                                                (e, method, args) -> {
                                                    assertFalse(
                                                            asynchronous,
                                                            "async planning must not access"
                                                                    + " Entity");
                                                    return switch (method.getName()) {
                                                        case "hashCode" ->
                                                                System.identityHashCode(e);
                                                        case "equals" -> e == args[0];
                                                        case "setFuseTicks" -> {
                                                            fuse[0] = (int) args[0];
                                                            if (fuse[0] == 0) detonated++;
                                                            else assertTrue(fuse[0] > 1);
                                                            yield null;
                                                        }
                                                        case "isValid" -> true;
                                                        case "getFuseTicks" -> fuse[0];
                                                        case "getLocation" -> {
                                                            var scratch = (Location) args[0];
                                                            locations.add(scratch);
                                                            scratch.setWorld(location.getWorld());
                                                            scratch.set(
                                                                    location.getX(),
                                                                    location.getY(),
                                                                    location.getZ());
                                                            yield scratch;
                                                        }
                                                        case "remove" -> {
                                                            removed++;
                                                            yield null;
                                                        }
                                                        default ->
                                                                throw new AssertionError(
                                                                        method.getName());
                                                    };
                                                });
                                    }
                                    default -> throw new AssertionError(m.getName());
                                };
                            });
            BukkitTask task =
                    proxy(
                            BukkitTask.class,
                            (p, m, a) -> m.getName().equals("getTaskId") ? 1 : null);
            BukkitScheduler scheduler =
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                switch (m.getName()) {
                                    case "runTaskTimerAsynchronously" ->
                                            generator = (Runnable) a[1];
                                    case "runTaskTimer" -> trackers.add((Runnable) a[1]);
                                    case "runTask" -> commits.add((Runnable) a[1]);
                                    case "cancelTask" -> {
                                        return null;
                                    }
                                    default -> throw new AssertionError(m.getName());
                                }
                                return task;
                            });
            field(Bukkit.class, "server")
                    .set(
                            null,
                            proxy(
                                    Server.class,
                                    (p, m, a) ->
                                            switch (m.getName()) {
                                                case "getScheduler" -> scheduler;
                                                case "getWorld" -> {
                                                    assertFalse(asynchronous);
                                                    yield world;
                                                }
                                                default -> throw new AssertionError(m.getName());
                                            }));
            var plugin = allocate(TestPlugin.class);
            var config = allocate(TNTRunConfig.class);
            var yaml = new YamlConfiguration();
            config.bindActiveRuntimeWorld("fixture");
            set(config, "configuration", yaml);
            set(config, "copies", 1);
            set(config, "copySize", new Vector(100, 100, 100));
            set(config, "copyLayoutOrigin", new Vector(-50, 0, -50));
            set(config, "copyLayoutStep", new Vector(192, 0, 0));
            config.setCopySpawn(new Location(world, 0, 50, 0));
            set(plugin, "server", Bukkit.getServer());
            InstanceFixture.plugin(area, plugin);
            set(area.slot(), "scheduler", scheduler);
            InstanceFixture.configure(area, config);
            InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
        }

        void start() throws Exception {
            invoke("startTntRain");
        }

        void stop() throws Exception {
            invoke("cancelTerrainTasks");
        }

        void invoke(String name) throws Exception {
            var m = TNTRunSession.class.getDeclaredMethod(name);
            m.setAccessible(true);
            m.invoke(area);
        }

        void async() {
            asynchronous = true;
            try {
                generator.run();
            } finally {
                asynchronous = false;
            }
        }

        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, previous);
        }
    }
}
