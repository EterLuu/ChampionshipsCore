package ink.ziip.championshipscore.api.game.buildmart.mechanics;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.buildmart.model.BuildMartMaterialZone;

import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

class BuildMartMaterialRefillSchedulerTest {
    private final List<BuildMartMaterialZone> restored = new ArrayList<>();
    private final BuildMartMaterialRefillScheduler refills =
            new BuildMartMaterialRefillScheduler(restored::add);
    private final BuildMartMaterialZone first = zone(0);
    private final BuildMartMaterialZone second = zone(10);

    @Test
    void untouchedZonesNeverRefillAndAHarvestRefillsExactlyOnceAfterTwentySeconds() {
        advance(2400);
        assertTrue(restored.isEmpty());

        refills.onHarvest(first, now);
        advance(399);
        assertTrue(restored.isEmpty());
        advance(1);
        assertEquals(List.of(first), restored);
        advance(2400);
        assertEquals(List.of(first), restored);

        refills.onHarvest(first, now);
        advance(400);
        assertEquals(List.of(first, first), restored);
    }

    @Test
    void repeatedHarvestResetsOnlyThatZonesDeadline() {
        refills.onHarvest(first, now);
        advance(100);
        refills.onHarvest(second, now);
        advance(299);
        // Config reads create new zone objects; the saved snapshot id identifies the same zone.
        refills.onHarvest(
                new BuildMartMaterialZone(first.snapshotId(), first.pos1(), first.pos2()), now);
        advance(1);
        assertTrue(restored.isEmpty());
        advance(100);
        assertEquals(List.of(second), restored);
        advance(298);
        assertEquals(List.of(second), restored);
        advance(1);
        assertEquals(List.of(second, first), restored);
    }

    @Test
    void tickWraparoundKeepsTheIdleWindow() {
        now = Integer.MAX_VALUE - 200;
        refills.onHarvest(first, now);
        advance(399);
        assertTrue(restored.isEmpty());
        advance(1);
        assertEquals(List.of(first), restored);
    }

    @Test
    void newRoundDoesNotInheritAPendingHarvest() {
        refills.onHarvest(second, 0);
        var next = new BuildMartMaterialRefillScheduler(restored::add);
        next.onHarvest(first, 399);
        next.tick(400);
        assertTrue(restored.isEmpty());
        next.tick(799);
        assertEquals(List.of(first), restored);
    }

    private int now;

    private void advance(int ticks) {
        now += ticks;
        refills.tick(now);
    }

    private static BuildMartMaterialZone zone(int x) {
        return new BuildMartMaterialZone(
                UUID.randomUUID(), new Vector(x, 0, 0), new Vector(x + 2, 2, 2));
    }
}
