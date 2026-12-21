package ink.ziip.championshipscore.core.game.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.bingo.BingoStartRequest;
import ink.ziip.championshipscore.spi.game.world.*;
import ink.ziip.championshipscore.spi.game.world.WorldExecutionGateway;
import ink.ziip.championshipscore.spi.game.world.WorldExecutionMode;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

class WorldExecutionRouterTest {
    private static final BingoStartRequest<ChampionshipTeam> EVENT =
            new BingoStartRequest<>("bingo", true, GameRunMode.EVENT);

    @Test
    void admissionFollowsTheActiveExecutionPlane() {
        FakeGateway local = new FakeGateway(WorldExecutionMode.LOCAL, true);
        FakeGateway remote = new FakeGateway(WorldExecutionMode.REMOTE, false);
        WorldExecutionRouter router = new WorldExecutionRouter(local);

        assertTrue(router.canStart(EVENT));
        assertTrue(router.start(EVENT).toCompletableFuture().join());

        router.activateRemote(GameTypeEnum.Bingo, remote);
        assertEquals(WorldExecutionMode.LOCAL, router.mode(GameTypeEnum.MineHunt));
        var hunt =
                new MineHuntStartRequest<ChampionshipTeam>(
                        java.util.UUID.randomUUID(), java.util.List.of());
        assertTrue(router.canStart(hunt));
        router.activateRemote(GameTypeEnum.MineHunt, remote);
        assertFalse(router.canStart(hunt));
        assertFalse(router.canStart(EVENT));
        assertFalse(router.start(EVENT).toCompletableFuture().join());

        assertEquals(1, local.starts);
        assertEquals(1, remote.starts);
        router.activateLocal();
        assertEquals(WorldExecutionMode.LOCAL, router.mode(GameTypeEnum.Bingo));
        assertTrue(router.canStart(EVENT));
    }

    private static final class FakeGateway implements WorldExecutionGateway<ChampionshipTeam> {
        private final WorldExecutionMode mode;
        private final boolean available;
        private int starts;

        private FakeGateway(WorldExecutionMode mode, boolean available) {
            this.mode = mode;
            this.available = available;
        }

        @Override
        public WorldExecutionMode mode() {
            return mode;
        }

        @Override
        public boolean canStart(WorldStartRequest<ChampionshipTeam> request) {
            return available;
        }

        @Override
        public CompletionStage<Boolean> start(WorldStartRequest<ChampionshipTeam> request) {
            starts++;
            return CompletableFuture.completedFuture(available);
        }
    }
}
