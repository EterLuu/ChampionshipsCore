package ink.ziip.championshipscore.games.tntrun.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.games.registry.PartitionedGridFixture;
import ink.ziip.championshipscore.games.tntrun.TNTRunManager;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;

class TNTRunGridTest {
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
            f.assertBalanced(id -> session.getPlayerSpawnLocations().get(id).getBlockX() / 128);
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
