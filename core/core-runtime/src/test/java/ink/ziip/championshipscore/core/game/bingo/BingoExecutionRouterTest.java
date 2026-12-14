package ink.ziip.championshipscore.core.game.bingo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.bingo.BingoExecutionGateway;
import ink.ziip.championshipscore.spi.game.bingo.BingoExecutionMode;
import ink.ziip.championshipscore.spi.game.bingo.BingoStartRequest;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

class BingoExecutionRouterTest {
    private static final BingoStartRequest<ChampionshipTeam> EVENT =
            new BingoStartRequest<>("bingo", true, GameRunMode.EVENT);

    @Test
    void admissionFollowsTheActiveExecutionPlane() {
        FakeGateway local = new FakeGateway(BingoExecutionMode.LOCAL, true);
        FakeGateway remote = new FakeGateway(BingoExecutionMode.REMOTE, false);
        BingoExecutionRouter router = new BingoExecutionRouter(local);

        assertTrue(router.canStart(EVENT));
        assertTrue(router.start(EVENT).toCompletableFuture().join());

        router.activateRemote(remote);
        assertFalse(router.canStart(EVENT));
        assertFalse(router.start(EVENT).toCompletableFuture().join());

        assertEquals(1, local.starts);
        assertEquals(1, remote.starts);
        router.activateLocal();
        assertEquals(BingoExecutionMode.LOCAL, router.mode());
        assertTrue(router.canStart(EVENT));
    }

    private static final class FakeGateway implements BingoExecutionGateway<ChampionshipTeam> {
        private final BingoExecutionMode mode;
        private final boolean available;
        private int starts;

        private FakeGateway(BingoExecutionMode mode, boolean available) {
            this.mode = mode;
            this.available = available;
        }

        @Override
        public BingoExecutionMode mode() {
            return mode;
        }

        @Override
        public boolean canStart(BingoStartRequest<ChampionshipTeam> request) {
            return available;
        }

        @Override
        public CompletionStage<Boolean> start(BingoStartRequest<ChampionshipTeam> request) {
            starts++;
            return CompletableFuture.completedFuture(available);
        }
    }
}
