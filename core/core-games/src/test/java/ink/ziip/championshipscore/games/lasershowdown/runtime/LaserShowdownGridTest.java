package ink.ziip.championshipscore.games.lasershowdown.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.games.lasershowdown.LaserShowdownManager;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.registry.PartitionedGridFixture;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;

class LaserShowdownGridTest {
    @ParameterizedTest
    @MethodSource("ink.ziip.championshipscore.games.registry.PartitionedGridFixture#cases")
    void scalesAndBalancesOnlySelectedCells(int teamsCount, String option) throws Exception {
        try (var f = new PartitionedGridFixture(teamsCount, option)) {
            var config = f.configure(new LaserShowdownConfig(f.plugin, "test"));

            var section = config.ensurePlayerSpawnPoints();
            var names = List.of("alpha", "Bravo", "cell", "delta");
            for (int i : List.of(2, 0, 3, 1))
                section.set(
                        names.get(i),
                        java.util.stream.IntStream.range(0, 32)
                                .mapToObj(
                                        z ->
                                                java.util.Map.of(
                                                        "x", i * 100, "y", 70, "z", z, "yaw", 0,
                                                        "pitch", 0))
                                .toList());

            var slot = new LaserShowdownManager(f.plugin).createSlot(config);
            var session = new LaserShowdownSession(f.request(slot));
            InstanceFixture.bind(session, GameStageEnum.LOADING);
            session.worldsReady();
            assertEquals(f.expected, session.activeSubArenas());

            session.assignSpawnLocations();
            f.assertBalanced(id -> session.assignments.seat(id).arena());
            assertEquals(
                    f.expected.stream().map(names::get).toList(),
                    List.copyOf(session.namedSpectatorLocations().keySet()));
            assertEquals(
                    f.expected,
                    session.namedSpectatorLocations().values().stream()
                            .map(p -> p.getBlockX() / 100)
                            .toList());
            assertEquals(
                    f.expected,
                    session.preloadLocations().stream()
                            .map(p -> p.getBlockX() / 100)
                            .distinct()
                            .toList());
            assertTrue(session.spectatorArenaLocations().isEmpty());
            for (int i = 0; i < 20; i++)
                assertTrue(f.expected.contains(session.spectatorSpawn().getBlockX() / 100));
        }
    }

    @Test
    void generatedCopiesKeepPhysicalNumbersAndRejectInactiveBounds() throws Exception {
        try (var f = new PartitionedGridFixture(8, "2,4")) {
            var config = f.configure(new LaserShowdownConfig(f.plugin, "test"));
            config.setTemplateBounds(new Vector(), new Vector(19, 89, 19));
            config.setCopyLayoutOrigin(new Vector());
            config.setCopyLayoutStep(new Vector(128, 0, 128));
            config.setCopySize(new Vector(20, 90, 20));
            config.ensurePlayerSpawnPoints()
                    .set(
                            "area1",
                            List.of(
                                    java.util.Map.of(
                                            "x", 5, "y", 70, "z", 5, "yaw", 0, "pitch", 0)));
            var slot = new LaserShowdownManager(f.plugin).createSlot(config);
            var session = new LaserShowdownSession(f.request(slot));
            InstanceFixture.bind(session, GameStageEnum.LOADING);
            session.worldsReady();
            var spawns = config.arenaSpawns();
            for (int i = 0; i < spawns.size(); i++) {
                assertEquals(f.expected.contains(i), !slot.notInArea(spawns.get(i).getFirst()));
            }
            assertEquals(
                    List.of("area2", "area4"),
                    List.copyOf(slot.namedSpectatorLocations().keySet()));
            assertEquals(
                    List.of(spawns.get(1).getFirst(), spawns.get(3).getFirst()),
                    session.preloadLocations());
            assertTrue(session.inside(session.spectatorSpawn()));
        }
    }
}
