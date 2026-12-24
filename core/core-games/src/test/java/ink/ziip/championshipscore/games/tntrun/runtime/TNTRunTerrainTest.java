package ink.ziip.championshipscore.games.tntrun.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.games.tntrun.TNTRunManager;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class TNTRunTerrainTest {
    @Test
    void areaUsesOneSamplerAndBatchedEightTickRemoval() throws Exception {
        try (var f = new Fixture()) {
            f.start();
            f.floor.step();
            assertEquals(3, f.floor.reads);
            assertEquals(1, f.floor.schedules);
            f.floor.advance(7);
            assertTrue(f.floor.changes.isEmpty());
            f.floor.step();
            assertEquals(2, f.floor.changes.size());
        }
    }

    @Test
    void inactiveTowerIsNeverProbedOrModified() throws Exception {
        try (var f = new Fixture()) {
            f.person.x += 128;
            f.start();
            f.floor.advance(10);
            assertEquals(0, f.floor.reads);
            assertTrue(f.floor.changes.isEmpty());
        }
    }

    @Test
    void stoppedDisposedOrReusedRunCannotReadTheOldPlayersLocation() throws Exception {
        for (String state : List.of("stop", "disposed", "generation", "terrain")) {
            try (var f = new Fixture()) {
                f.start();
                switch (state) {
                    case "stop" -> InstanceFixture.stage(f.area.slot(), GameStageEnum.END);
                    case "disposed" -> set(f.area.slot(), "disposed", true);
                    case "generation" -> set(f.area.slot(), "startGeneration", 2L);
                    case "terrain" -> set(f.area, "terrainGeneration", 2);
                }
                f.floor.advance(9);
                assertEquals(0, f.floor.locationReads, state);
                assertTrue(f.floor.changes.isEmpty(), state);
            }
        }
    }

    @Test
    void terrainCancellationInvalidatesQueuedRemovalBeforeNewRun() throws Exception {
        try (var f = new Fixture()) {
            f.start();
            f.floor.step();
            f.cancel();
            f.start();
            f.floor.advance(8);
            assertTrue(f.floor.changes.isEmpty());
            f.floor.step();
            assertEquals(2, f.floor.changes.size());
        }
    }

    @Test
    void eliminatedAndSpectatingPlayersCannotSampleOrCommitTerrain() throws Exception {
        for (boolean spectator : List.of(false, true)) {
            for (boolean alreadySampled : List.of(false, true)) {
                try (var f = new Fixture()) {
                    f.start();
                    if (alreadySampled) f.floor.advance(1);
                    if (spectator) f.person.mode = GameMode.SPECTATOR;
                    else f.area.getDeathPlayer().add(f.person.id);
                    f.floor.advance(9);
                    assertEquals(alreadySampled ? 1 : 0, f.floor.locationReads);
                    assertTrue(f.floor.changes.isEmpty());
                }
            }
        }
    }

    @Test
    void releaseGracePrecedesFirstSampleAndEightTickDelay() throws Exception {
        for (Integer grace : Arrays.asList(null, 3)) {
            try (var f = new Fixture(grace)) {
                f.start();
                f.floor.advance(grace == null ? 25 : grace);
                assertEquals(0, f.floor.locationReads);
                f.floor.advance(8);
                assertTrue(f.floor.changes.isEmpty());
                f.floor.step();
                assertEquals(2, f.floor.changes.size());
            }
        }
    }

    private static final class Area extends TNTRunSession {
        private Area() {
            super(null);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Object previous = field(Bukkit.class, "server").get(null);
        final TNTRunFloorTrackerTest.Fixture floor = new TNTRunFloorTrackerTest.Fixture();
        final TNTRunFloorTrackerTest.Person person = floor.add(.5, 70, .5);
        final Area area = InstanceFixture.isolated(Area.class);

        Fixture() throws Exception {
            this(0);
        }

        Fixture(Integer grace) throws Exception {
            var plugin = allocate(TestPlugin.class);
            set(plugin, "server", floor.server);
            set(plugin, "isEnabled", true);
            var manager = allocate(GameManager.class);
            set(manager, "spectatorManager", new SpectatorManager(plugin, manager));
            set(plugin, "gameManager", manager);
            field(Bukkit.class, "server").set(null, floor.server);
            InstanceFixture.plugin(area, plugin);
            set(area.slot(), "scheduler", floor.scheduler);
            InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
            InstanceFixture.roster(area, new ArrayList<>(List.of(person.id)));
            set(area, "deathPlayer", new ArrayList<>());
            var config = new TNTRunConfig(plugin, "test");
            set(config, "configuration", new YamlConfiguration());
            config.bindActiveRuntimeWorld("grid");
            config.setFloorGraceTicks(grace);
            config.setCopies(2);
            config.setCopySize(new Vector(16, 96, 16));
            config.setCopyLayoutOrigin(new Vector());
            config.setCopyLayoutStep(new Vector(128, 0, 0));
            InstanceFixture.configure(area, config);
            set(area, "venue", TNTRunManager.layout(config));
        }

        void start() throws Exception {
            invoke("startFloorTracking");
        }

        void cancel() throws Exception {
            invoke("cancelTerrainTasks");
        }

        void invoke(String name) throws Exception {
            var method = TNTRunSession.class.getDeclaredMethod(name);
            method.setAccessible(true);
            method.invoke(area);
        }

        public void close() throws Exception {
            cancel();
            field(Bukkit.class, "server").set(null, previous);
        }
    }
}
