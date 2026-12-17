package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.TextDisplay;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Consumer;

class BasinFootprintsTest {
    @Test
    void cappedRingReusesLiveAndExpiredMarksAndClosesIdleDisplays() {
        var world = mock(World.class);
        var displays = new ArrayList<TextDisplay>();
        when(world.spawn(
                        any(Location.class),
                        eq(TextDisplay.class),
                        org.mockito.ArgumentMatchers.<Consumer<TextDisplay>>any()))
                .thenAnswer(
                        call -> {
                            var display = mock(TextDisplay.class);
                            when(display.isValid()).thenReturn(true);
                            when(display.teleport(any(Location.class))).thenReturn(true);
                            displays.add(display);
                            return display;
                        });
        var trail = new BasinFootprints(null);
        var glyph = net.kyori.adventure.text.Component.text("step");
        for (int i = 0; i <= BasinFootprints.MAX_LIVE_MARKS; i++)
            trail.stamp(new Location(world, i, 64, 0), glyph, 0);
        assertEquals(160, displays.size());
        verify(displays.getFirst()).teleport(any(Location.class));
        verify(displays.getFirst()).text(glyph);
        trail.tick(100, java.util.Map.of());
        trail.stamp(new Location(world, 1, 64, 1), glyph, 101);
        assertEquals(160, displays.size());
        trail.close();
        trail.close();
        for (var d : displays) verify(d).remove();
    }

    @Test
    void keepsOrdinaryStepsAndThinsCrowdedTrailsIndependently() {
        var budget = new BasinFootprints.TrailBudget();
        UUID runner = UUID.randomUUID();
        assertTrue(budget.admit(runner, 1, 126));
        assertTrue(budget.admit(runner, 2, 127));
        assertFalse(budget.admit(runner, 17, 128));
        assertTrue(budget.admit(UUID.randomUUID(), 17, 128));
        assertTrue(budget.admit(runner, 18, 128));
    }

    @Test
    void continuousSprintingKeepsAllSixtyFourTrailsWithoutThousandsOfDisplays() {
        var budget = new BasinFootprints.TrailBudget();
        var expiry = new ArrayDeque<Integer>();
        int[] steps = new int[64];
        for (int tick = 0; tick < 400; tick++) {
            while (!expiry.isEmpty() && expiry.getFirst() <= tick) expiry.removeFirst();
            for (int i = 0; i < steps.length; i++) {
                if (budget.admit(new UUID(0, i), tick, expiry.size())) {
                    expiry.addLast(tick + 100);
                    steps[i]++;
                }
            }
            assertTrue(expiry.size() <= 512);
        }
        for (int n : steps) assertTrue(n >= 25);
    }
}
