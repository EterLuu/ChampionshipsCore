package ink.ziip.championshipscore.core.game.world;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation.Key;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation.Route;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

class RemoteWorldRecoveryTest {
    @Test
    void subscriptionsCoverEveryCurrentAndOrphanRouteOnce() {
        var recovery = new RemoteWorldRecovery(null, null);
        var held =
                new RemoteWorldReservation(
                        new Key(UUID.randomUUID(), 1), "world-1", "minehunt", List.of());
        var old =
                new RemoteWorldReservation(new Key(UUID.randomUUID(), 1), "worker-old", List.of());
        assertEquals(
                Set.of(old.route(), held.route(), new Route("world-1", "bingo")),
                recovery.restoreRoutes("world-1", List.of(held, old)));
        assertTrue(recovery.available("world-1", "bingo"));
        assertFalse(recovery.available("world-1", "minehunt"));
        assertFalse(recovery.available("world-1"));
        assertTrue(recovery.available("worker-old", "minehunt"));
        assertFalse(recovery.available("worker-old", "bingo"));
        assertEquals("minehunt", held.abortCommand("recovery", null).slotId());
        recovery.close();
        assertFalse(recovery.available("world-1", "bingo"));
    }

    @Test
    void localModeStillDrainsBothSlotsWithoutOpeningExtraConsumers() {
        var recovery = new RemoteWorldRecovery(null, null);
        var first =
                new RemoteWorldReservation(
                        new Key(UUID.randomUUID(), 1), "world-1", "minehunt", List.of());
        var second =
                new RemoteWorldReservation(new Key(UUID.randomUUID(), 1), "world-1", List.of());
        var third = new RemoteWorldReservation(new Key(UUID.randomUUID(), 1), "world-2", List.of());
        assertEquals(
                Set.of(first.route(), second.route(), third.route()),
                recovery.restoreRoutes(null, List.of(first, second, third)));
        assertEquals(Set.of("world-1", "world-2"), recovery.outstandingWorkers());
    }
}
