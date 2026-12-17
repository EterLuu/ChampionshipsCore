package ink.ziip.championshipscore.games.buildmart.mechanics;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class BuildMartSelfMapRendererTest {
    @Test
    void projectsInBoundsAndOffMapBaseLocationsWithSixteenWayDirection() {
        BuildMartSelfMapRenderer.CursorPlacement center =
                BuildMartSelfMapRenderer.project(192.0, 192.0, 0F, 192, 192, 2, true, null);
        assertTrue(center.inBounds());
        assertTrue(center.self());
        assertEquals(0, center.x());
        assertEquals(0, center.z());
        assertEquals(0, center.rotation());

        BuildMartSelfMapRenderer.CursorPlacement baseOffMap =
                BuildMartSelfMapRenderer.project(2000.0, 192.0, 90F, 192, 192, 2, false, "Ally");
        assertFalse(baseOffMap.inBounds());
        assertFalse(baseOffMap.self());
        assertEquals("Ally", baseOffMap.label());
        assertEquals(127, baseOffMap.x());
        assertEquals(0, baseOffMap.z());
        assertEquals(4, baseOffMap.rotation());

        BuildMartSelfMapRenderer.CursorPlacement wrappedYaw =
                BuildMartSelfMapRenderer.project(-10.0, 10.0, -90F, 0, 0, 0, true, null);
        assertTrue(wrappedYaw.inBounds());
        assertEquals(12, wrappedYaw.rotation());
    }
}
