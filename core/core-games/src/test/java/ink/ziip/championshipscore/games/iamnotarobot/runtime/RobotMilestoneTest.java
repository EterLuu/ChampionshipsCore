package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.games.iamnotarobot.model.VerificationRun;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class RobotMilestoneTest {
    private static final class Track extends ArenaSlot<RobotConfig> {
        Track(TestPlugin plugin) {
            super(
                    plugin,
                    GameTypeEnum.IAmNotARobot,
                    new RobotConfig(plugin, "test"),
                    request -> new RobotSession(request, null));
        }

        @Override
        public String getWorldName() {
            return "inst_eval16";
        }

        @Override
        public void addPlayerPoints(UUID id, double amount) {
            InstanceFixture.award(this, id, amount);
        }
    }

    @Test
    void unsetSpectatorSpawnUsesTheMountedSlotBeforeLanesAreAssigned() throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "gameManager", allocate(GameManager.class));
        var slot = allocate(Track.class);
        set(slot, "plugin", plugin);
        set(slot, "gameConfig", allocate(RobotConfig.class));
        InstanceFixture.initialize(slot);
        var session =
                new RobotSession(
                        InstanceFixture.request(slot, List.of(), List.of()),
                        allocate(SliderMaps.class));
        var world = mock(World.class);
        try (var server = mockStatic(Bukkit.class)) {
            assertNull(session.spectatorSpawn());
            server.when(() -> Bukkit.getWorld("inst_eval16")).thenReturn(world);
            var spawn = session.spectatorSpawn();
            assertSame(world, spawn.getWorld());
            assertEquals(
                    VerificationCourse.GRID
                            .origin(0)
                            .add(new Vector(9.5, VerificationCourse.HEIGHT, 5.5)),
                    spawn.toVector());
        }
    }

    private static RobotSession.Lane lane(VerificationRun run, UUID... members) {
        return new RobotSession.Lane(
                null,
                null,
                null,
                List.of(members),
                new int[0],
                null,
                null,
                0,
                null,
                List.of(),
                null,
                run,
                null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void laterTeamCanPostFasterSplitWithoutCreditingProvisionalPointsTwice() throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "gameManager", allocate(GameManager.class));
        var slot = allocate(Track.class);
        set(slot, "plugin", plugin);
        set(slot, "gameConfig", allocate(RobotConfig.class));
        InstanceFixture.initialize(slot);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        var session =
                new RobotSession(
                        InstanceFixture.request(slot, List.of(), List.of(a, b, c)),
                        allocate(SliderMaps.class));
        InstanceFixture.bind(session, GameStageEnum.PROGRESS);
        var first = new VerificationRun(2);
        var second = new VerificationRun(1);
        var lanes = (List<RobotSession.Lane>) field(RobotSession.class, "lanes").get(session);
        lanes.add(lane(first, a, b));
        lanes.add(lane(second, c));
        first.arrive(0, 10);
        first.arrive(1, 20);
        first.begin();
        first.completeWarehouse(120);
        assertEquals(Map.of(a, 100d, b, 100d), session.provisionalScores().orElseThrow());
        second.arrive(1, 90);
        second.begin();
        second.completeWarehouse(150);
        // Entry pays 100/90, warehouse pays 90/100. The first team splits its 190.
        var expected = Map.of(a, 95d, b, 95d, c, 190d);
        assertEquals(expected, session.provisionalScores().orElseThrow());
        assertTrue(slot.getPlayerPointsSnapshot().isEmpty());
        session.beforeSettlement();
        assertEquals(expected, slot.getPlayerPointsSnapshot());
    }
}
