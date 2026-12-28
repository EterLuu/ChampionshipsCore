package ink.ziip.championshipscore.games.laser.mechanics;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.laser.model.LaserGun;

import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

class LaserGunMechanicsTest {
    @Test
    void smgRetainsFractionalTickRemaindersWhileRecoveringFromLateInput() {
        // Tick-by-tick firing through LaserWeaponState is covered by LaserWeaponStateTest.
        assertEquals(4.0D / 3.0D, LaserGunMechanics.nextShot(0, null, LaserGun.SMG), 1.0E-9D);
        assertEquals(
                8.0D / 3.0D, LaserGunMechanics.nextShot(2, 4.0D / 3.0D, LaserGun.SMG), 1.0E-9D);
        assertEquals(101.333333333D, LaserGunMechanics.nextShot(100, 10.0D, LaserGun.SMG), 1.0E-9D);
    }

    @Test
    void firstShotAndQuietPeriodResetBurstWithoutSentinelOverflow() {
        assertEquals(0, LaserGunMechanics.burstShot(0, null, 0));
        assertEquals(0, LaserGunMechanics.burstShot(36000, null, 9));
        assertEquals(3, LaserGunMechanics.burstShot(31, 0, 2));
        assertEquals(0, LaserGunMechanics.burstShot(32, 0, 2));
    }

    private static final LaserStance.Reading STEADY = LaserStance.Reading.STEADY;
    private static final LaserStance.Reading MOVING = new LaserStance.Reading(true, 0);
    private static final LaserStance.Reading AIRBORNE = new LaserStance.Reading(true, 1);

    private static double spread(
            LaserGun gun, int burst, LaserStance.Reading stance, boolean sneaking, boolean aim) {
        return LaserGunMechanics.combatSpread(gun, burst, stance, sneaking, aim);
    }

    @Test
    void scopedSniperIsPreciseOnlyWhenSteady() {
        assertEquals(0, spread(LaserGun.SNIPER, 0, STEADY, false, true));
        assertEquals(0.025, spread(LaserGun.SNIPER, 3, STEADY, false, true), 1e-9);
        assertEquals(0.0175, spread(LaserGun.SNIPER, 3, STEADY, true, true), 1e-9);
        assertEquals(2, spread(LaserGun.SNIPER, 0, MOVING, false, true), 1e-9);
        assertEquals(1, spread(LaserGun.SNIPER, 0, MOVING, true, true), 1e-9);
        // A scoped jump shot must be worse than simply firing from the hip.
        assertTrue(
                spread(LaserGun.SNIPER, 0, AIRBORNE, false, true)
                        > spread(LaserGun.SNIPER, 0, STEADY, false, false));
    }

    @Test
    void everyFirstShotLosesAccuracyWhileMovingAndMoreInTheAir() {
        for (LaserGun gun : LaserGun.values()) {
            double steady = spread(gun, 0, STEADY, false, true);
            assertEquals(
                    steady + gun.movingSpreadDegrees(), spread(gun, 0, MOVING, false, true), 1e-9);
            assertEquals(
                    steady + gun.airborneSpreadDegrees(),
                    spread(gun, 0, AIRBORNE, false, true),
                    1e-9);
            assertTrue(gun.airborneSpreadDegrees() >= gun.movingSpreadDegrees() * 3, gun.id());
            assertTrue(gun.movingSpreadDegrees() >= LaserGun.SMG.movingSpreadDegrees(), gun.id());
            assertTrue(
                    gun.airborneSpreadDegrees() >= LaserGun.SMG.airborneSpreadDegrees(), gun.id());
            // Crouching mid-air is not a way out of the penalty.
            assertEquals(
                    spread(gun, 3, AIRBORNE, false, false), spread(gun, 3, AIRBORNE, true, false));
        }
    }

    /** Half-angle that covers a player's 0.9 block wide hit area at five blocks is about 5.1. */
    @Test
    void noWeaponCanRelyOnJumpShotsEvenAtCloseRange() {
        for (LaserGun gun : LaserGun.values())
            assertTrue(spread(gun, 0, AIRBORNE, false, true) > 5.1D, gun.id());
    }

    @Test
    void landingRecoveryFadesIntoTheMovingPenaltyInsteadOfStacking() {
        var landing = new LaserStance.Reading(true, 0.5);
        var settled = new LaserStance.Reading(true, 0.1);
        assertEquals(4.0, spread(LaserGun.RIFLE, 0, landing, false, false), 1e-9);
        assertEquals(1.8, spread(LaserGun.RIFLE, 0, settled, false, false), 1e-9);
    }

    @Test
    void aimingDoesNotChangeOtherWeaponsAndMachineCrouchingRetainsItsBenefit() {
        for (LaserGun gun : LaserGun.values()) {
            if (gun == LaserGun.SNIPER) continue;
            for (var stance : List.of(STEADY, MOVING, AIRBORNE))
                assertEquals(
                        spread(gun, 3, stance, true, false), spread(gun, 3, stance, true, true));
        }
        assertEquals(1.21, spread(LaserGun.MACHINE, 3, STEADY, true, false), 1e-9);
    }

    @Test
    void unscopedSniperAddsSixDegreesEvenToFirstShotsAndCrouching() {
        for (int burst : new int[] {0, 3})
            for (var stance : List.of(STEADY, MOVING, AIRBORNE))
                for (boolean crouched : new boolean[] {false, true})
                    assertTrue(
                            spread(LaserGun.SNIPER, burst, stance, crouched, false)
                                    >= spread(LaserGun.SNIPER, burst, stance, crouched, true)
                                            + 6.0D);
        assertEquals(6.0D, spread(LaserGun.SNIPER, 0, STEADY, false, false));
        assertEquals(6.1D, spread(LaserGun.SNIPER, 3, STEADY, false, false));
    }

    @Test
    void onlySmgAndMachineAreAutomaticAndMovementEffectsFollowTheHeldWeapon() {
        assertTrue(LaserGunMechanics.automatic(LaserGun.SMG));
        assertTrue(LaserGunMechanics.automatic(LaserGun.MACHINE));
        assertFalse(LaserGunMechanics.automatic(LaserGun.RIFLE));
        assertFalse(LaserGunMechanics.automatic(LaserGun.SHOTGUN));
        assertFalse(LaserGunMechanics.automatic(LaserGun.SNIPER));
        assertFalse(LaserGunMechanics.automatic(null));
        assertEquals(-1, LaserGunMechanics.speedAmplifier(LaserGun.SNIPER, false));
        assertEquals(-1, LaserGunMechanics.speedAmplifier(LaserGun.MACHINE, false));
        assertEquals(1, LaserGunMechanics.speedAmplifier(LaserGun.SMG, false));
        assertEquals(1, LaserGunMechanics.speedAmplifier(null, true));
        assertEquals(0, LaserGunMechanics.speedAmplifier(null, false));
        assertEquals(-1, LaserGunMechanics.speedAmplifier(LaserGun.RIFLE, false));
        assertEquals(0, LaserGunMechanics.speedAmplifier(LaserGun.SHOTGUN, false));
        // Sniper: Slowness I while held, Slowness III while aiming.
        assertEquals(0, LaserGunMechanics.slownessAmplifier(LaserGun.SNIPER, false));
        assertEquals(2, LaserGunMechanics.slownessAmplifier(LaserGun.SNIPER, true));
        assertEquals(0, LaserGunMechanics.slownessAmplifier(LaserGun.MACHINE, false));
        assertEquals(0, LaserGunMechanics.slownessAmplifier(LaserGun.MACHINE, true));
        for (LaserGun gun : List.of(LaserGun.RIFLE, LaserGun.SHOTGUN, LaserGun.SMG)) {
            assertEquals(-1, LaserGunMechanics.slownessAmplifier(gun, false), gun.id());
            assertEquals(-1, LaserGunMechanics.slownessAmplifier(gun, true), gun.id());
        }
        assertEquals(-1, LaserGunMechanics.slownessAmplifier(null, false));
    }

    @Test
    void bulletHitLowersCurrentMovementLevelForOneTemporaryStep() {
        assertEquals(-1, LaserGunMechanics.hitSpeedAmplifier(-1));
        assertEquals(-1, LaserGunMechanics.hitSpeedAmplifier(0));
        assertEquals(0, LaserGunMechanics.hitSpeedAmplifier(1));
        assertEquals(0, LaserGunMechanics.hitSlownessAmplifier(-1));
        assertEquals(1, LaserGunMechanics.hitSlownessAmplifier(0));
        assertEquals(3, LaserGunMechanics.hitSlownessAmplifier(2));
    }

    @Test
    void hitRegionUsesCurrentBoundingBoxIncludingCrouchedHeight() {
        for (double height : new double[] {1.8, 1.5}) {
            assertEquals(LaserGun.HitRegion.HEAD, levelShot(height, 0.90, 0));
            assertEquals(LaserGun.HitRegion.BODY, levelShot(height, 0.50, 0));
            assertEquals(LaserGun.HitRegion.LEGS, levelShot(height, 0.20, 0));
        }
    }

    @Test
    void shouldersAndNearMissesAroundTheHeadAreBodyHits() {
        assertEquals(LaserGun.HitRegion.BODY, levelShot(1.8, 0.76, 0));
        assertEquals(LaserGun.HitRegion.HEAD, levelShot(1.8, 0.82, 0.18));
        // The forgiving entity ray still accepts these, but they only brush the head.
        assertEquals(LaserGun.HitRegion.BODY, levelShot(1.8, 0.90, 0.25));
        assertEquals(LaserGun.HitRegion.BODY, levelShot(1.8, 0.90, 0.42));
        assertEquals(LaserGun.HitRegion.BODY, levelShot(1.8, 1.05, 0));
    }

    @Test
    void steepShotsAreJudgedByTheRayInsteadOfItsEntryHeight() {
        Vector eye = new Vector(0.3, 70, 0.3);
        assertEquals(
                LaserGun.HitRegion.HEAD,
                LaserGunMechanics.hitRegion(
                        victim(1.8), eye, new Vector(0, -1, 0), new Vector(0.3, 65.95, 0.3)));
        assertEquals(
                LaserGun.HitRegion.BODY,
                LaserGunMechanics.hitRegion(
                        victim(1.8),
                        new Vector(0.02, 70, 0.3),
                        new Vector(0, -1, 0),
                        new Vector(0.02, 65.95, 0.3)));
    }

    /** Horizontal ray at a height fraction, offset sideways from the target's centre. */
    private static LaserGun.HitRegion levelShot(double height, double fraction, double offset) {
        double y = 64 + height * fraction;
        return LaserGunMechanics.hitRegion(
                victim(height),
                new Vector(0.3 + offset, y, -10),
                new Vector(0, 0, 1),
                new Vector(0.3 + offset, y, -0.15));
    }

    private static Player victim(double height) {
        return (Player)
                Proxy.newProxyInstance(
                        Player.class.getClassLoader(),
                        new Class<?>[] {Player.class},
                        (p, m, a) -> new BoundingBox(0, 64, 0, 0.6, 64 + height, 0.6));
    }

    @Test
    void verticalAimAndFollowUpRecoilRemainFiniteAndNormalized() {
        for (LaserGun gun : LaserGun.values()) {
            for (Vector aim :
                    List.of(new Vector(0, 1, 0), new Vector(0, -1, 0), new Vector(0, 0, 1))) {
                Vector original = aim.clone();
                Vector recoil = LaserGunMechanics.recoil(aim, gun, 3);
                assertEquals(1.0, recoil.length(), 1e-9);
                assertEquals(original, aim);
                Vector shot = LaserGunMechanics.spread(recoil, gun.spreadDegrees());
                assertEquals(1.0, shot.length(), 1e-9);
            }
        }
    }
}
