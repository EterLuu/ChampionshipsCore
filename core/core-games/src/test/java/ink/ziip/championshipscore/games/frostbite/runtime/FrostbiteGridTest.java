package ink.ziip.championshipscore.games.frostbite.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.games.frostbite.FrostbiteManager;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.registry.PartitionedGridFixture;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.util.Vector;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;

class FrostbiteGridTest {
    @ParameterizedTest
    @MethodSource("ink.ziip.championshipscore.games.registry.PartitionedGridFixture#cases")
    void scalesAndBalancesOnlySelectedCells(int teamsCount, String option) throws Exception {
        try (var f = new PartitionedGridFixture(teamsCount, option)) {
            var config = f.configure(new FrostbiteConfig(f.plugin, "test"));

            config.setSpawnPoints(List.of(new ConfiguredLocation("grid", 5, 70, 5, 0f, 0f)));
            config.setItemPoints(List.of(new ConfiguredLocation("grid", 6, 70, 5, 0f, 0f)));
            config.setArenaMin(new Vector(0, 0, 0));
            config.setArenaMax(new Vector(15, 90, 15));
            var slot = new FrostbiteManager(f.plugin).createSlot(config);
            var session = new FrostbiteSession(f.request(slot));
            InstanceFixture.bind(session, GameStageEnum.LOADING);
            session.worldsReady();
            assertEquals(f.expected, session.activeSubArenas());

            var teams = f.teams.stream().map(team -> List.copyOf(team.getMembers())).toList();
            for (int round = 0; round < 4; round++) {
                var field = new FrostbiteRound(teams, round, session.activeSubArenas());
                f.assertBalanced(id -> field.seats().get(id).arena());
            }
            var points = session.preloadLocations();
            assertEquals(2 * f.expected.size(), points.size());
            assertTrue(points.stream().allMatch(session::inside));
            assertEquals(f.expected, List.copyOf(session.spectatorArenaLocations().keySet()));
        }
    }
}
