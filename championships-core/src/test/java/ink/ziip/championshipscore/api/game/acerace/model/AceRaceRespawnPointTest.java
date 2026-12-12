package ink.ziip.championshipscore.api.game.acerace.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

class AceRaceRespawnPointTest {
    @Test
    void highSpeedMovementStillCapturesARespawnMarkerAlongItsPath() {
        AceRaceRespawnPoint point = new AceRaceRespawnPoint(location(0, 65, 10));

        Location from = location(0, 65, 0);
        Location to = location(0, 65, 30);
        assertTrue(point.reached(from, to));
        assertEquals(1D / 3D, point.crossingProgress(from, to), 0.000001D);
    }

    @Test
    void captureRadiusIsFourBlocks() {
        AceRaceRespawnPoint point = new AceRaceRespawnPoint(location(0, 65, 0));

        assertTrue(point.reached(location(-10, 65, 3.9), location(10, 65, 3.9)));
        assertFalse(point.reached(location(-10, 65, 4.1), location(10, 65, 4.1)));
    }

    @Test
    void inclusiveBoundsWorkForReverseMovementAndOnlyRejectOutsideTheSphere() {
        var point = new AceRaceRespawnPoint(location(-8, 65, -2));
        assertEquals(0.5D, point.crossingProgress(location(12, 69, -2), location(-28, 69, -2)));
        assertEquals(1D, point.crossingProgress(location(-8, 90, -2), location(-8, 69, -2)));
        assertEquals(0D, point.crossingProgress(location(-8, 65, -6), location(-8, 65, -12)));
        assertFalse(point.reached(location(-8, 65, -6.01), location(-8, 65, -12)));
        assertFalse(point.reached(location(-4, 69, -2), location(-4, 69, -2)));
    }

    @Test
    void recoveryLocationCannotBeChangedThroughInputOrEitherAccessor() {
        Location source = location(0, 70, 10);
        var point = new AceRaceRespawnPoint(source);
        source.setZ(100);
        point.location().setZ(200);
        point.destination().setZ(300);
        assertTrue(point.reached(location(0, 70, 0), location(0, 70, 20)));
        assertFalse(point.reached(location(0, 70, 90), location(0, 70, 110)));
        assertEquals(10, point.destination().getZ());
    }

    private static Location location(double x, double y, double z) {
        return new Location(null, x, y, z);
    }
}
