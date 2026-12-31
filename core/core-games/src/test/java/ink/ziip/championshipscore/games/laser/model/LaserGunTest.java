package ink.ziip.championshipscore.games.laser.model;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

class LaserGunTest {
    @Test
    void rifleKeepsThreeBodyHitsThroughMidrangeAndFallsOffBeyondIt() {
        for (double distance : new double[] {0, 10, 20}) {
            assertEquals(40D, LaserGun.RIFLE.damage(LaserGun.HitRegion.BODY, distance));
            assertEquals(3, hitsToKill(LaserGun.RIFLE, LaserGun.HitRegion.BODY, distance));
        }
        assertEquals(3, hitsToKill(LaserGun.RIFLE, LaserGun.HitRegion.BODY, 42));
        assertEquals(4, hitsToKill(LaserGun.RIFLE, LaserGun.HitRegion.BODY, 43));
        assertEquals(22D, LaserGun.RIFLE.damage(LaserGun.HitRegion.BODY, 80), 1e-9);
    }

    @ParameterizedTest
    @CsvSource({"SMG, 6, 16", "MACHINE, 5, 20"})
    void automaticWeaponsKeepTheirBodyHitCountsAndNeedFourHeadshots(
            LaserGun gun, int bodyHits, int range) {
        for (int distance = 0; distance <= range; distance++) {
            assertEquals(bodyHits, hitsToKill(gun, LaserGun.HitRegion.BODY, distance));
            assertEquals(4, hitsToKill(gun, LaserGun.HitRegion.HEAD, distance));
        }
    }

    @Test
    void onlyTheSniperEliminatesAFullHealthPlayerWithOneHeadshot() {
        for (double distance : new double[] {0, 24, 48}) {
            assertEquals(1, hitsToKill(LaserGun.SNIPER, LaserGun.HitRegion.HEAD, distance));
            assertEquals(2, hitsToKill(LaserGun.SNIPER, LaserGun.HitRegion.BODY, distance));
            for (LaserGun gun : List.of(LaserGun.RIFLE, LaserGun.SMG, LaserGun.MACHINE))
                assertTrue(
                        hitsToKill(gun, LaserGun.HitRegion.HEAD, distance) >= 2,
                        gun + " at " + distance);
        }
        assertEquals(2, hitsToKill(LaserGun.RIFLE, LaserGun.HitRegion.HEAD, 0));
    }

    /** Players are tracked for 48 blocks, so every band has to be decided inside that distance. */
    @Test
    void eachWeaponLeadsInItsOwnBand() {
        double machine = LaserGun.MACHINE.crouchedSpread(LaserGun.MACHINE.spreadDegrees());
        assertTrue(sustained(LaserGun.SHOTGUN, 4) > sustained(LaserGun.SMG, 4));
        assertTrue(sustained(LaserGun.SMG, 8) > sustained(LaserGun.SHOTGUN, 8));
        for (LaserGun gun : List.of(LaserGun.RIFLE, LaserGun.MACHINE, LaserGun.SNIPER))
            assertTrue(sustained(LaserGun.SMG, 8) > sustained(gun, 8), gun.id());
        for (double distance : new double[] {24, 34}) {
            assertTrue(sustained(LaserGun.RIFLE, distance) > sustained(LaserGun.SMG, distance));
            assertTrue(
                    sustained(LaserGun.MACHINE, distance, machine)
                            > sustained(LaserGun.SMG, distance));
        }
        for (LaserGun gun : List.of(LaserGun.RIFLE, LaserGun.SMG, LaserGun.SHOTGUN))
            assertTrue(sustained(LaserGun.SNIPER, 45, 0.0D) > sustained(gun, 45), gun.id());
    }

    private static double sustained(LaserGun gun, double distance) {
        return sustained(gun, distance, gun.spreadDegrees());
    }

    /** Body damage per second scaled by the share of the spread square covering a player. */
    private static double sustained(LaserGun gun, double distance, double spread) {
        if (distance > gun.range()) return 0.0D;
        double radius = Math.max(1.0E-9, distance * Math.tan(Math.toRadians(spread)));
        double landed = Math.min(1.0D, 0.45D / radius) * Math.min(1.0D, 1.05D / radius);
        return gun.damage(LaserGun.HitRegion.BODY, distance)
                * gun.pellets()
                * gun.shotsPerSecond()
                * landed;
    }

    private static int hitsToKill(LaserGun gun, LaserGun.HitRegion region, double distance) {
        return (int) Math.ceil(100 / gun.damage(region, distance));
    }

    @ParameterizedTest
    @CsvSource({
        "SNIPER, GOLDEN_SHOVEL, 3, 60, 1.5, 1, 80, 150, 85, 55",
        "RIFLE, COPPER_HOE, 12, 50, 5.25, 1, 80, 75, 40, 25",
        "SMG, IRON_SPEAR, 25, 40, 15.0, 1, 80, 30, 18, 11",
        "MACHINE, STONE_SPEAR, 60, 70, 10.0, 1, 80, 32, 20, 14",
        "SHOTGUN, DIAMOND_AXE, 6, 50, 2.5, 8, 20, 21, 17, 12"
    })
    void weaponsUseRequestedTransportMagazineCadenceAndPointBlankDamage(
            LaserGun gun,
            Material material,
            int magazine,
            int reloadTicks,
            double shotsPerSecond,
            int pellets,
            int range,
            double head,
            double body,
            double legs) {
        assertEquals(
                List.of(
                        material,
                        magazine,
                        reloadTicks,
                        shotsPerSecond,
                        pellets,
                        range,
                        head,
                        body,
                        legs),
                List.of(
                        gun.material(),
                        gun.magazine(),
                        gun.reloadTicks(),
                        gun.shotsPerSecond(),
                        gun.pellets(),
                        gun.range(),
                        gun.damage(LaserGun.HitRegion.HEAD, 0),
                        gun.damage(LaserGun.HitRegion.BODY, 0),
                        gun.damage(LaserGun.HitRegion.LEGS, 0)));
    }

    @Test
    void distanceFalloffKeepsSniperAndRifleFlatterThanSmg() {
        double sniperLoss =
                LaserGun.SNIPER.damage(LaserGun.HitRegion.BODY, 80)
                        / LaserGun.SNIPER.damage(LaserGun.HitRegion.BODY, 0);
        double rifleLoss =
                LaserGun.RIFLE.damage(LaserGun.HitRegion.BODY, 80)
                        / LaserGun.RIFLE.damage(LaserGun.HitRegion.BODY, 0);
        double smgLoss =
                LaserGun.SMG.damage(LaserGun.HitRegion.BODY, 80)
                        / LaserGun.SMG.damage(LaserGun.HitRegion.BODY, 0);
        double machineLoss =
                LaserGun.MACHINE.damage(LaserGun.HitRegion.BODY, 80)
                        / LaserGun.MACHINE.damage(LaserGun.HitRegion.BODY, 0);
        assertTrue(sniperLoss > rifleLoss);
        assertTrue(rifleLoss > smgLoss);
        assertTrue(machineLoss > smgLoss);
        assertEquals(0.30D, smgLoss, 1.0E-9);
        assertEquals(0.70D, machineLoss, 1.0E-9);
        assertEquals(14D, LaserGun.MACHINE.damage(LaserGun.HitRegion.BODY, 80), 1.0E-9D);
        assertEquals(81.6D, LaserGun.SNIPER.damage(LaserGun.HitRegion.BODY, 80), 1.0E-9D);
        assertTrue(LaserGun.SNIPER.damage(LaserGun.HitRegion.HEAD, 80) > 100.0D);
    }

    @Test
    void itemIdsRoundTripWithoutDependingOnDisplayNames() {
        for (LaserGun gun : LaserGun.values()) {
            assertSame(gun, LaserGun.fromId("gun:" + gun.id()));
            assertSame(gun, LaserGun.fromId(gun.id().toUpperCase()));
            assertSame(gun, LaserGun.fromMaterial(gun.material()));
        }
        assertNull(LaserGun.fromId("gun:unknown"));
    }

    @Test
    void burstSpreadStartsAccurateAndReachesWeaponMaximum() {
        assertEquals(0.0D, LaserGun.SNIPER.spreadDegrees(0));
        assertEquals(0.0D, LaserGun.RIFLE.spreadDegrees(0));
        assertEquals(0.9D, LaserGun.RIFLE.spreadDegrees(3));
        assertTrue(
                LaserGun.SMG.spreadDegrees(0) < LaserGun.SMG.spreadDegrees(1)
                        && LaserGun.SMG.spreadDegrees(1) < LaserGun.SMG.spreadDegrees(3));
        assertEquals(4.5D, LaserGun.SHOTGUN.spreadDegrees(0));
    }

    @Test
    void machineGunGetsAnExtraAccuracyBenefitWhileCrouching() {
        double machineStanding = LaserGun.MACHINE.spreadDegrees();
        double rifleStanding = LaserGun.RIFLE.spreadDegrees();

        assertEquals(1.21D, LaserGun.MACHINE.crouchedSpread(machineStanding), 1.0E-9);
        assertEquals(
                0.55D, LaserGun.MACHINE.crouchedSpread(machineStanding) / machineStanding, 1.0E-9);
        assertEquals(0.70D, LaserGun.RIFLE.crouchedSpread(rifleStanding) / rifleStanding, 1.0E-9);
    }

    @Test
    void automaticWeaponsUsePredictableFollowUpRecoil() {
        assertEquals(0.0D, LaserGun.RIFLE.recoilPitchDegrees(0));
        assertTrue(LaserGun.RIFLE.recoilPitchDegrees(1) < LaserGun.RIFLE.recoilPitchDegrees(3));
        assertTrue(LaserGun.RIFLE.recoilPitchDegrees(3) >= 0.35D);
        assertTrue(Math.abs(LaserGun.SMG.recoilYawDegrees(1)) >= 0.10D);
        assertNotEquals(LaserGun.SMG.recoilYawDegrees(1), LaserGun.SMG.recoilYawDegrees(2));
        assertEquals(0.0D, LaserGun.SNIPER.recoilPitchDegrees(4));
        assertEquals(0.0D, LaserGun.SHOTGUN.recoilYawDegrees(4));
    }
}
