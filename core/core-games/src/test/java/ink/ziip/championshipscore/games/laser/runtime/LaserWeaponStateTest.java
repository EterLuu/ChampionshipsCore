package ink.ziip.championshipscore.games.laser.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponState.ReloadChange;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

class LaserWeaponStateTest {
    @ParameterizedTest
    @EnumSource(LaserGun.class)
    void emptyMagazineReloadsAtItsOwnDeadline(LaserGun gun) {
        var weapons = new LaserWeaponState();
        UUID player = UUID.randomUUID();
        int shots = 0;
        int tick = 0;
        while (shots < gun.magazine()) {
            if (weapons.shoot(player, gun, tick, true) == LaserWeaponState.FireResult.FIRED)
                shots++;
            if (shots < gun.magazine()) tick++;
        }
        assertEquals(0, weapons.ammo(player, gun));
        assertEquals(gun, weapons.reloadGun(player));
        assertEquals(
                LaserWeaponState.FireResult.RELOADING,
                weapons.shoot(player, gun, tick + gun.reloadTicks() - 1, true));
        assertEquals(
                LaserWeaponState.FireResult.FIRED,
                weapons.shoot(player, gun, tick + gun.reloadTicks(), true));
        assertEquals(gun.magazine() - 1, weapons.ammo(player, gun));
    }

    @Test
    void smgCarriesThirdTickShotDeadlinesAcrossWholeTicks() {
        var weapons = new LaserWeaponState();
        UUID player = UUID.randomUUID();
        List<Integer> fired = new ArrayList<>();
        for (int tick = 0; tick <= 10; tick++)
            if (weapons.shoot(player, LaserGun.SMG, tick, true)
                    == LaserWeaponState.FireResult.FIRED) fired.add(tick);
        assertEquals(List.of(0, 2, 3, 4, 6, 7, 8, 10), fired);
    }

    @ParameterizedTest
    @CsvSource({"SNIPER,6", "RIFLE,21", "SMG,60", "MACHINE,40", "SHOTGUN,10"})
    void uninterruptedFourSecondsUseRequestedRateWithoutWholeTickRounding(
            LaserGun gun, int expected) {
        var weapons = new LaserWeaponState();
        UUID player = UUID.randomUUID();
        int shots = 0;
        for (int tick = 0; tick < 80; tick++) {
            if (weapons.shoot(player, gun, tick, true) == LaserWeaponState.FireResult.FIRED) {
                shots++;
                // Benchmark fire cadence independently of the separately tested reload duration.
                weapons.equip(player, gun);
            }
        }
        assertEquals(expected, shots);
    }

    @Test
    void multipleInputsInTheSameTickCannotBypassCadenceAndLateInputCannotCatchUp() {
        var weapons = new LaserWeaponState();
        UUID player = UUID.randomUUID();
        assertEquals(
                LaserWeaponState.FireResult.FIRED, weapons.shoot(player, LaserGun.SMG, 0, true));
        assertEquals(
                LaserWeaponState.FireResult.COOLDOWN, weapons.shoot(player, LaserGun.SMG, 0, true));
        assertEquals(
                LaserWeaponState.FireResult.FIRED, weapons.shoot(player, LaserGun.SMG, 100, true));
        assertEquals(
                LaserWeaponState.FireResult.COOLDOWN,
                weapons.shoot(player, LaserGun.SMG, 100, true));
        assertEquals(
                LaserWeaponState.FireResult.COOLDOWN,
                weapons.shoot(player, LaserGun.SMG, 101, true));
        assertEquals(
                LaserWeaponState.FireResult.FIRED, weapons.shoot(player, LaserGun.SMG, 102, true));
    }

    @Test
    void manualReloadInterruptionAndWrongHeldGunCannotRefill() {
        var weapons = new LaserWeaponState();
        UUID player = UUID.randomUUID();
        assertFalse(weapons.requestReload(player, LaserGun.RIFLE, 0, true));
        weapons.shoot(player, LaserGun.RIFLE, 0, true);
        assertTrue(weapons.requestReload(player, LaserGun.RIFLE, 1, true));
        assertFalse(weapons.completeReload(player, LaserGun.SMG, 100));
        assertEquals(LaserGun.RIFLE, weapons.cancelReload(player));
        assertFalse(weapons.completeReload(player, LaserGun.RIFLE, 100));
        assertEquals(11, weapons.ammo(player, LaserGun.RIFLE));
    }

    @Test
    void quickSwapAbandonsAReloadThatStillHasRoundsSoTheGunFiresAgain() {
        var weapons = new LaserWeaponState();
        UUID player = UUID.randomUUID();
        weapons.shoot(player, LaserGun.RIFLE, 0, true);
        assertTrue(weapons.requestReload(player, LaserGun.RIFLE, 1, true));
        assertEquals(ReloadChange.NONE, weapons.hold(player, LaserGun.RIFLE, 10, true));
        assertEquals(ReloadChange.STOPPED, weapons.hold(player, null, 11, true));
        assertEquals(ReloadChange.NONE, weapons.hold(player, LaserGun.RIFLE, 12, true));
        assertEquals(11, weapons.ammo(player, LaserGun.RIFLE));
        assertEquals(
                LaserWeaponState.FireResult.FIRED, weapons.shoot(player, LaserGun.RIFLE, 12, true));
        // A reload asked for again starts over; only empty magazines keep progress.
        assertTrue(weapons.requestReload(player, LaserGun.RIFLE, 13, true));
        assertEquals(LaserGun.RIFLE.reloadTicks(), weapons.reloadRemaining(player, 13));
    }

    @ParameterizedTest
    @EnumSource(LaserGun.class)
    void emptyMagazinePausesAwayFromTheGunAndResumesWithoutAnyKey(LaserGun gun) {
        var weapons = new LaserWeaponState();
        UUID player = UUID.randomUUID();
        weapons.setAmmo(player, 0);
        assertEquals(ReloadChange.STARTED, weapons.hold(player, gun, 100, true));
        assertEquals(gun.reloadTicks(), weapons.reloadRemaining(player, 100));
        assertEquals(ReloadChange.STOPPED, weapons.hold(player, null, 115, true));
        for (int tick = 116; tick < 400; tick++)
            assertEquals(ReloadChange.NONE, weapons.hold(player, null, tick, true));
        assertEquals(0, weapons.ammo(player, gun));
        assertEquals(ReloadChange.STARTED, weapons.hold(player, gun, 400, true));
        int left = gun.reloadTicks() - 15;
        assertEquals(left, weapons.reloadRemaining(player, 400));
        assertEquals(ReloadChange.NONE, weapons.hold(player, gun, 400 + left - 1, true));
        assertEquals(ReloadChange.COMPLETED, weapons.hold(player, gun, 400 + left, true));
        assertEquals(gun.magazine(), weapons.ammo(player, gun));
        assertEquals(ReloadChange.NONE, weapons.hold(player, gun, 401 + left, true));
        // The kept progress belongs to that one reload.
        weapons.setAmmo(player, 0);
        assertEquals(ReloadChange.STARTED, weapons.hold(player, gun, 500, true));
        assertEquals(gun.reloadTicks(), weapons.reloadRemaining(player, 500));
    }

    @Test
    void equippingOrANewLifeDropsKeptProgressAndIneligiblePlayersNeverReload() {
        var weapons = new LaserWeaponState();
        UUID player = UUID.randomUUID();
        weapons.setAmmo(player, 0);
        assertEquals(ReloadChange.NONE, weapons.hold(player, LaserGun.RIFLE, 0, false));
        weapons.hold(player, LaserGun.RIFLE, 0, true);
        weapons.hold(player, null, 40, true);
        weapons.equip(player, LaserGun.SMG);
        assertEquals(LaserGun.SMG, weapons.equipped(player));
        weapons.setAmmo(player, 0);
        assertEquals(ReloadChange.STARTED, weapons.hold(player, LaserGun.SMG, 50, true));
        assertEquals(LaserGun.SMG.reloadTicks(), weapons.reloadRemaining(player, 50));
        assertEquals(ReloadChange.NONE, weapons.hold(player, LaserGun.SMG, 500, false));
        weapons.forget(player);
        assertNull(weapons.equipped(player));
        assertEquals(ReloadChange.NONE, weapons.hold(player, LaserGun.SMG, 501, true));
        assertEquals(LaserGun.SMG.magazine(), weapons.ammo(player, LaserGun.SMG));
    }

    @Test
    void swordCadenceIgnoresClickSpeedAndNeedsTwoHits() {
        var weapons = new LaserWeaponState();
        UUID player = UUID.randomUUID();
        List<Integer> hits = new ArrayList<>();
        for (int tick = 0; tick < 40; tick++) if (weapons.melee(player, tick, true)) hits.add(tick);
        assertEquals(List.of(0, 12, 24, 36), hits);
        assertFalse(weapons.melee(player, 100, false));
        assertTrue(LaserWeaponState.MELEE_DAMAGE * 2 < 100);
        assertTrue(LaserWeaponState.MELEE_DAMAGE * 3 >= 100);
        weapons.close();
        assertFalse(weapons.melee(player, 200, true));
    }

    @Test
    void equippingWithinLifePreservesDeadlineButNewLifeClearsIt() {
        var weapons = new LaserWeaponState();
        UUID player = UUID.randomUUID();
        weapons.shoot(player, LaserGun.SNIPER, 0, true);
        weapons.equip(player, LaserGun.RIFLE);
        assertEquals(
                LaserWeaponState.FireResult.COOLDOWN,
                weapons.shoot(player, LaserGun.RIFLE, 1, true));
        weapons.forget(player);
        assertEquals(
                LaserWeaponState.FireResult.FIRED, weapons.shoot(player, LaserGun.RIFLE, 1, true));
        assertEquals(0, weapons.burstShot(player));
    }

    @Test
    void ineligibleCallsAndTerminalMatchCannotRecreateWeaponState() {
        var weapons = new LaserWeaponState();
        UUID player = UUID.randomUUID();
        weapons.shoot(player, LaserGun.RIFLE, 0, true);
        assertEquals(
                LaserWeaponState.FireResult.NOT_READY,
                weapons.shoot(player, LaserGun.RIFLE, 10, false));
        assertFalse(weapons.requestReload(player, LaserGun.RIFLE, 10, false));
        assertEquals(11, weapons.ammo(player, LaserGun.RIFLE));
        weapons.requestReload(player, LaserGun.RIFLE, 10, true);
        weapons.close();
        weapons.equip(player, LaserGun.RIFLE);
        weapons.setAmmo(player, 1);
        assertFalse(weapons.completeReload(player, LaserGun.RIFLE, 100));
        assertFalse(weapons.requestReload(player, LaserGun.RIFLE, 100, true));
        assertEquals(
                LaserWeaponState.FireResult.NOT_READY,
                weapons.shoot(player, LaserGun.RIFLE, 100, true));
        assertEquals(12, weapons.ammo(player, LaserGun.RIFLE));
        assertFalse(weapons.reloading(player));
    }

    @Test
    void playersAndConcurrentMatchesWithTheSameUuidRemainIndependent() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var box = new LaserWeaponState();
        var showdown = new LaserWeaponState();
        box.shoot(first, LaserGun.RIFLE, 0, true);
        box.requestReload(first, LaserGun.RIFLE, 1, true);
        assertEquals(12, box.ammo(second, LaserGun.RIFLE));
        assertEquals(
                LaserWeaponState.FireResult.FIRED, showdown.shoot(first, LaserGun.RIFLE, 1, true));
        box.close();
        assertEquals(11, showdown.ammo(first, LaserGun.RIFLE));
        assertFalse(showdown.reloading(first));
    }
}
