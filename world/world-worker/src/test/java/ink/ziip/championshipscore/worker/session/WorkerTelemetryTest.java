package ink.ziip.championshipscore.worker.session;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

class WorkerTelemetryTest {
    @Test
    void mixedRosterAndExpiry() {
        var bot = UUID.randomUUID();
        var deadlines = Map.of(bot, 100L);
        assertTrue(WorkerSessionAudience.authorized(deadlines, bot, 99));
        assertFalse(WorkerSessionAudience.authorized(deadlines, UUID.randomUUID(), 99));
        assertFalse(WorkerSessionAudience.authorized(deadlines, bot, 100));
        assertFalse(WorkerSessionAudience.authorized(Map.of(), bot, 99));
    }
}
