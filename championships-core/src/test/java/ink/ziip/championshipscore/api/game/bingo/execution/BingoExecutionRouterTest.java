package ink.ziip.championshipscore.api.game.bingo.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.api.game.model.GameRunMode;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

class BingoExecutionRouterTest {
    private static final BingoStartRequest EVENT =
            new BingoStartRequest("bingo", true, GameRunMode.EVENT);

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

    private static final class FakeGateway implements BingoExecutionGateway {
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
        public boolean canStart(BingoStartRequest request) {
            return available;
        }

        @Override
        public CompletionStage<Boolean> start(BingoStartRequest request) {
            starts++;
            return CompletableFuture.completedFuture(available);
        }
    }
}
