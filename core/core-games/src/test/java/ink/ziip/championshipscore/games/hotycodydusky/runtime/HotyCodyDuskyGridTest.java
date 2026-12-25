package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.games.hotycodydusky.HotyCodyDuskyManager;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.registry.PartitionedGridFixture;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;

class HotyCodyDuskyGridTest {
    @Test
    void nativePearlsCannotBypassTheCustomLandingChecks() throws Exception {
        try (var f = new PartitionedGridFixture(2, "all")) {
            var config = f.configure(new HotyCodyDuskyConfig(f.plugin, "test"));
            config.setCopies(4);
            config.prepareCopyGrid(new Vector(16, 96, 16));
            config.setCopySpawn(new Location(f.world, 4, 1, 4));
            config.setCeilingOffset(12);
            config.setItemAllowlist(List.of("PEARL"));
            var slot = new HotyCodyDuskyManager(f.plugin).createSlot(config);
            var session = new HotyCodyDuskySession(f.request(slot));
            InstanceFixture.bind(session, GameStageEnum.PROGRESS);
            var from = new Location(f.world, 4, 1, 4);
            var roof = new Location(f.world, 4, 13, 4);
            assertTrue(session.insideBasin(0, from));
            assertFalse(session.insideBasin(0, roof));
            var player = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
            org.mockito.Mockito.when(player.getUniqueId()).thenReturn(f.players.getFirst());
            var event =
                    new org.bukkit.event.player.PlayerTeleportEvent(
                            player,
                            from,
                            roof,
                            org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.ENDER_PEARL);
            new HotyCodyDuskyEvents(session).onChorusTeleport(event);
            assertTrue(event.isCancelled());
        }
    }

    @ParameterizedTest
    @MethodSource("ink.ziip.championshipscore.games.registry.PartitionedGridFixture#cases")
    void scalesAndBalancesOnlySelectedCells(int teamsCount, String option) throws Exception {
        try (var f = new PartitionedGridFixture(teamsCount, option)) {
            var config = f.configure(new HotyCodyDuskyConfig(f.plugin, "test"));

            config.setCopies(4);
            config.prepareCopyGrid(new Vector(16, 96, 16));
            config.setCopySpawn(new Location(f.world, 4, 70, 4));
            config.setItemSpawns(List.of(new Vector(5, 70, 5)));
            config.setElevatorBase(new Vector(6, 70, 6));
            var slot = new HotyCodyDuskyManager(f.plugin).createSlot(config);
            var session = new HotyCodyDuskySession(f.request(slot));
            InstanceFixture.bind(session, GameStageEnum.LOADING);
            session.worldsReady();
            assertEquals(f.expected, session.activeSubArenas());

            f.assertBalanced(session::arenaOf);
            assertEquals(f.expected, List.copyOf(session.spectatorArenaLocations().keySet()));
            var points = session.preloadLocations();
            assertEquals(3 * f.expected.size(), points.size());
            assertTrue(points.stream().allMatch(session::inside));
            for (int i = 0; i < 4; i++)
                assertEquals(f.expected.contains(i), session.inside(config.spawn(i)));
        }
    }

    @Test
    void twoSoloPlayersShareOneBasinEvenWhenAllRequested() throws Exception {
        try (var f = new PartitionedGridFixture(2, "all", 1)) {
            var config = f.configure(new HotyCodyDuskyConfig(f.plugin, "test"));

            config.setCopies(4);
            config.prepareCopyGrid(new Vector(16, 96, 16));
            config.setCopySpawn(new Location(f.world, 4, 70, 4));
            config.setItemSpawns(List.of(new Vector(5, 70, 5)));
            config.setElevatorBase(new Vector(6, 70, 6));
            var slot = new HotyCodyDuskyManager(f.plugin).createSlot(config);
            var session = new HotyCodyDuskySession(f.request(slot));
            InstanceFixture.bind(session, GameStageEnum.LOADING);
            session.worldsReady();
            assertEquals(List.of(0), session.activeSubArenas());
            assertTrue(f.players.stream().allMatch(id -> session.arenaOf(id) == 0));
            assertEquals(List.of(0), List.copyOf(slot.spectatorArenaLocations().keySet()));
            assertEquals(3, session.preloadLocations().size());
            assertFalse(session.inside(config.spawn(1)));
        }
    }
}
