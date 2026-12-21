package ink.ziip.championshipscore.worker.routing;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class WorkerRespawnFallbackTest {
    @Test
    void nativeReturnsPreserveValidBedsAndRedirectHoldingWorld() {
        var death = WorkerRespawnFallback.Return.DEATH;
        var exit = WorkerRespawnFallback.Return.END;
        assertTrue(WorkerRespawnFallback.needsFallback(death, false, false, false));
        assertFalse(WorkerRespawnFallback.needsFallback(death, true, false, false));
        assertTrue(WorkerRespawnFallback.needsFallback(death, true, false, true));
        assertFalse(WorkerRespawnFallback.needsFallback(exit, true, true, false));
        assertFalse(WorkerRespawnFallback.needsFallback(exit, true, false, false));
        assertTrue(WorkerRespawnFallback.needsFallback(exit, false, false, false));
    }
}
