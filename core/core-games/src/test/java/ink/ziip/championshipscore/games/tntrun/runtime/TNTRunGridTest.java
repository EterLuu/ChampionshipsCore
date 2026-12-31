package ink.ziip.championshipscore.games.tntrun.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.games.registry.PartitionedGridFixture;
import ink.ziip.championshipscore.games.tntrun.TNTRunManager;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;

class TNTRunGridTest {
    @Test
    void partiallyOutOfBoundsSpawnsAreIgnoredAndClearedOnGridPreparation() throws Exception {
        try (var f = new PartitionedGridFixture(2, "1")) {
            var config = f.configure(new TNTRunConfig(f.plugin, "test"));
            config.setCopies(4);
            config.setAreaPos1(new Vector());
            config.setAreaPos2(new Vector(15, 95, 15));
            var size = new Vector(16, 96, 16);
            var grid = config.prepareCopyGrid(size);
            var spawn = new ConfiguredLocation("grid", 8.5, 70, 8.5, 90, 0);
            config.setSpawnPoints(
                    List.of(
                            new ConfiguredLocation(null, 4.5, 75.9, 4.5, 0, 0),
                            new ConfiguredLocation(null, 4.5, 75.9, 132.5, 0, 0)));

            assertEquals(List.of(config.getSpawnPoints().getFirst()), config.spawnAnchors(0));
            config.setCopySpawn(spawn.resolve(name -> f.world));
            assertEquals(List.of(spawn), config.spawnAnchors(0));
            assertEquals(List.of(spawn.offset(grid.delta(1))), config.spawnAnchors(1));

            config.prepareCopyGrid(size);
            assertTrue(config.getSpawnPoints().isEmpty());
        }
    }

    @Test
    void sixtyFourOnOneCopyUseDistinctFloorBlocksAndBothAuthoredOffsets() throws Exception {
        try (var f = new PartitionedGridFixture(16, "1")) {
            var config = f.configure(new TNTRunConfig(f.plugin, "test"));
            config.setCopies(4);
            config.setCopySize(new Vector(16, 96, 16));
            config.setCopyLayoutOrigin(new Vector());
            config.setCopyLayoutStep(new Vector(128, 0, 0));
            config.setEliminationY(50D);
            config.setCopySpawn(new Location(f.world, 8, 70, 8));
            config.setSpawnPoints(
                    List.of(
                            new ConfiguredLocation(null, 4.5, 70, 4.5, 0, 0),
                            new ConfiguredLocation(null, 11.5, 70, 11.5, 90, 0)));
            assertEquals(
                    List.of(132.5, 139.5),
                    config.spawnAnchors(1).stream().map(ConfiguredLocation::x).toList());
            var slot = new TNTRunManager(f.plugin).createSlot(config);
            var session = new TNTRunSession(f.request(slot));
            InstanceFixture.bind(session, GameStageEnum.LOADING);
            session.worldsReady();
            session.assignSpawns();
            var cells = new java.util.HashSet<Vector>();
            for (var at : session.getPlayerSpawnLocations().values()) {
                assertTrue(
                        cells.add(new Vector(at.getBlockX(), at.getBlockY() - 1, at.getBlockZ())));
            }
            assertEquals(64, cells.size());
            assertTrue(cells.contains(new Vector(4, 69, 4)));
            assertTrue(cells.contains(new Vector(11, 69, 11)));
        }
    }

    @ParameterizedTest
    @MethodSource("ink.ziip.championshipscore.games.registry.PartitionedGridFixture#cases")
    void scalesAndBalancesOnlySelectedCells(int teamsCount, String option) throws Exception {
        try (var f = new PartitionedGridFixture(teamsCount, option)) {
            var config = f.configure(new TNTRunConfig(f.plugin, "test"));

            config.setCopies(4);
            config.setCopySize(new Vector(16, 96, 16));
            config.setCopyLayoutOrigin(new Vector());
            config.setCopyLayoutStep(new Vector(128, 0, 0));
            config.setEliminationY(50D);
            config.setCopySpawn(new Location(f.world, 4, 70, 4));

            var slot = new TNTRunManager(f.plugin).createSlot(config);
            var session = new TNTRunSession(f.request(slot));
            InstanceFixture.bind(session, GameStageEnum.LOADING);
            session.worldsReady();
            assertEquals(f.expected, session.activeSubArenas());

            session.assignSpawns();
            if (teamsCount == 16 && f.expected.size() == 4)
                assertEquals(
                        64, session.getPlayerSpawnLocations().values().stream().distinct().count());
            f.assertBalanced(session::focusArena);
            session.getPlayerSpawnLocations()
                    .forEach(
                            (id, spawn) ->
                                    assertEquals(spawn.getBlockX() / 128, session.focusArena(id)));
            assertEquals(f.expected, List.copyOf(session.spectatorArenaLocations().keySet()));
            assertEquals(
                    f.expected,
                    session.preloadLocations().stream()
                            .map(p -> p.getBlockX() / 128)
                            .distinct()
                            .toList());
            for (int i = 0; i < 4; i++) {
                var point = new Location(f.world, 128 * i + 4, 70, 4);
                assertEquals(f.expected.contains(i), session.inside(point));
                assertEquals(f.expected.contains(i), !session.notInPlayerArea(point));
            }
        }
    }
}
