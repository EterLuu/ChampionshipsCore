package ink.ziip.championshipscore.core.game.manager;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.manager.WorldSlotScheduler.Claim;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation.Route;

import org.junit.jupiter.api.Test;

import java.util.UUID;

class WorldSlotSchedulerTest {
    @Test
    void independentRoutesAndFencedHandoff() {
        var scheduler = new WorldSlotScheduler();
        var bingo = new Route("world-1", "bingo");
        var hunt = new Route("world-1", "minehunt");
        var first = new Claim(bingo, UUID.randomUUID(), 1);
        var other = new Claim(hunt, UUID.randomUUID(), 1);
        var next = new Claim(bingo, UUID.randomUUID(), 1);
        assertTrue(scheduler.reserve(first, null));
        assertTrue(scheduler.reserve(other, null));
        assertFalse(scheduler.reserve(next, null));
        assertFalse(scheduler.reserve(next, other));
        assertFalse(scheduler.reserve(new Claim(hunt, UUID.randomUUID(), 1), other));
        assertTrue(scheduler.reserve(next, first));
        scheduler.released(first);
        scheduler.released(first);
        assertFalse(scheduler.available(bingo));
        scheduler.released(other);
        assertTrue(scheduler.available(hunt));
        assertFalse(scheduler.available(bingo));
        scheduler.released(next);
        assertTrue(scheduler.available(bingo));
    }
}
