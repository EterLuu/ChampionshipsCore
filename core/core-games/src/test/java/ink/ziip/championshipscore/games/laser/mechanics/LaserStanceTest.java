package ink.ziip.championshipscore.games.laser.mechanics;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.UUID;

class LaserStanceTest {
    /** Vanilla jump heights above the take-off point, one per tick, ending at the landing tick. */
    private static final double[] JUMP = {
        0.42, 0.753, 1.001, 1.166, 1.249, 1.252, 1.177, 1.024, 0.796, 0.495, 0.121, 0
    };

    private final LaserStance stance = new LaserStance();
    private final UUID player = UUID.randomUUID();
    private int tick;
    private double x;
    private double y = 64;

    @Test
    void walkingSneakingAndScopedStepsCountAsMovingUntilThePlayerStops() {
        for (double speed : new double[] {0.216, 0.119, 0.065}) {
            walk(speed, 0, 6);
            assertFalse(read(true).moving());
            walk(speed, 1, 3);
            assertTrue(read(true).moving(), "speed " + speed);
            // Ground friction carries the player on for a moment after the key is released.
            for (double slide = speed * 0.546; slide > 0.003; slide *= 0.546) step(slide, y, true);
            assertFalse(read(true).moving(), "stopped from " + speed);
        }
    }

    @Test
    void delayedMovementPacketsDoNotFlickerBetweenStates() {
        walk(0.216, 1, 3);
        for (int i = 0; i < 4; i++)
            for (double moved : new double[] {0, 0, 0.648}) {
                step(moved, y, true);
                assertTrue(read(true).moving());
            }
    }

    @Test
    void aJumpIsUnsteadyFromItsFirstAirborneTickAndRecoversAfterLanding() {
        walk(0, 0, 3);
        assertEquals(LaserStance.Reading.STEADY, read(true));
        // The packet that leaves the ground can be followed by a shot before the next sample.
        assertEquals(1, stance.read(player, tick, y + JUMP[0], false).airborne());
        double ground = y;
        for (double height : JUMP) {
            step(0, ground + height, height == 0);
            if (height > 0) assertEquals(1, read(false).airborne());
        }
        for (int left = LaserStance.LANDING_RECOVERY_TICKS - 1; left >= 0; left--) {
            assertEquals(
                    left / (double) LaserStance.LANDING_RECOVERY_TICKS,
                    read(true).airborne(),
                    1e-9);
            step(0, ground, true);
        }
    }

    @Test
    void bunnyHoppingNeverRegainsAnAccurateGroundTick() {
        walk(0.28, 1, 3);
        double ground = y;
        for (int hop = 0; hop < 3; hop++)
            for (double height : JUMP) {
                step(0.28, ground + height, height == 0);
                assertTrue(read(height == 0).airborne() > 0.8);
            }
    }

    @Test
    void walkingDownStairsIsMovingButNotAirborne() {
        walk(0.2, 1, 3);
        for (int stair = 0; stair < 4; stair++) {
            double top = y;
            for (double drop : new double[] {0.078, 0.233, 0.463, 0.5}) {
                step(0.2, top - drop, drop == 0.5);
                assertEquals(new LaserStance.Reading(true, 0), read(drop == 0.5));
            }
        }
        step(0.2, y - 0.7, false);
        assertEquals(1, read(false).airborne());
    }

    @Test
    void teleportsNewLivesAndClosedMatchesStartSteady() {
        walk(0.3, 1, 3);
        step(0.3, y + 1, false);
        step(50, y + 20, true);
        assertEquals(LaserStance.Reading.STEADY, read(true));
        step(0.3, y + 1, false);
        stance.forget(player);
        assertEquals(LaserStance.Reading.STEADY, read(true));
        stance.close();
        walk(0.3, 1, 3);
        assertEquals(LaserStance.Reading.STEADY, read(true));
    }

    private void walk(double speed, int direction, int ticks) {
        for (int i = 0; i < ticks; i++) step(speed * direction, y, true);
    }

    private void step(double distance, double nextY, boolean grounded) {
        x += distance;
        y = nextY;
        stance.sample(player, ++tick, x, y, 0, grounded);
    }

    private LaserStance.Reading read(boolean grounded) {
        return stance.read(player, tick, y, grounded);
    }
}
