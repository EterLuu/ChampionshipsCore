package ink.ziip.championshipscore.games.laserbox.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunItems;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponState;
import ink.ziip.championshipscore.support.MessageConfigurations;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@ExtendWith(ConfigurationStateExtension.class)
class LaserBoxMeleeTest {
    private final Player red = player();
    private final Player redMate = player();
    private final Player blue = player();
    private final LaserBoxSession area = mock(LaserBoxSession.class);
    private final LaserBoxLoadout loadout = mock(LaserBoxLoadout.class);
    private final LaserBoxRound round = new LaserBoxRound();
    private final LaserBoxCombat combat = new LaserBoxCombat(area, null);

    @BeforeEach
    void open() throws Exception {
        MessageConfigurations.defaults();
        var slot = mock(ArenaSlot.class);
        ink.ziip.championshipscore.support.TestObjects.set(area, "round", round);
        ink.ziip.championshipscore.support.TestObjects.set(area, "loadout", loadout);
        doReturn(slot).when(area).slot();
        when(slot.isGameplayParticipant(any(UUID.class))).thenReturn(true);
        var roster = List.of(red.getUniqueId(), redMate.getUniqueId(), blue.getUniqueId());
        when(area.participants()).thenReturn(roster);
        when(area.active(any())).thenReturn(true);
        when(area.combatLive()).thenReturn(true);
        when(area.isGameplayParticipant(any(Player.class))).thenReturn(true);
        when(area.right(red.getUniqueId())).thenReturn(true);
        when(area.right(redMate.getUniqueId())).thenReturn(true);
    }

    @Test
    void swordHitsAtItsOwnCadenceWithoutPushingOrSlowing() {
        combat.melee(red, redMate);
        combat.melee(red, blue);
        combat.melee(red, blue);
        assertEquals(66D, round.health(blue.getUniqueId()));
        assertEquals(100D, round.health(redMate.getUniqueId()));
        verify(blue, never()).setVelocity(any());
        verify(loadout, never()).slow(any(), anyInt());
        verify(loadout).syncGunSelection(red);
    }

    @Test
    void thirdSwingEliminatesAFullHealthPlayer() {
        for (double left : new double[] {66D, 32D}) {
            combat.melee(red, blue);
            assertEquals(left, round.health(blue.getUniqueId()));
            for (int tick = 0; tick < LaserWeaponState.MELEE_INTERVAL_TICKS; tick++)
                round.advance();
        }
        assertEquals(
                LaserBoxRound.DamageResult.ELIMINATED,
                round.damage(
                        blue.getUniqueId(),
                        false,
                        false,
                        red.getUniqueId(),
                        LaserWeaponState.MELEE_DAMAGE));
    }

    @Test
    void shieldAbsorbsOneSwingAndProtectionAbsorbsAll() {
        round.shield(blue.getUniqueId(), 1);
        combat.melee(red, blue);
        assertEquals(100D, round.health(blue.getUniqueId()));
        assertEquals(0, round.shield(blue.getUniqueId()));
        for (int tick = 0; tick < LaserWeaponState.MELEE_INTERVAL_TICKS; tick++) round.advance();
        round.protect(blue.getUniqueId());
        combat.melee(red, blue);
        assertEquals(100D, round.health(blue.getUniqueId()));
    }

    @Test
    void shieldAndProtectionBlockBulletFeedbackAndSlow() {
        round.shield(blue.getUniqueId(), 1);
        for (int attempt = 0; attempt < 2; attempt++) {
            assertFalse(
                    combat.hit(
                            blue,
                            red.getUniqueId(),
                            true,
                            false,
                            false,
                            40,
                            "rifle",
                            LaserGun.HitRegion.BODY,
                            true));
            round.protect(blue.getUniqueId());
        }
        verify(blue, never()).playHurtAnimation(anyFloat());
        verify(loadout, never()).slow(any(), anyInt());
        assertEquals(100D, round.health(blue.getUniqueId()));
    }

    @Test
    void lessonKeepsAmmunitionAndSwordInTheirMatchSlots() {
        Map<Integer, String> slots = new HashMap<>();
        var inventory = red.getInventory();
        doAnswer(
                        call -> {
                            slots.put(call.getArgument(0), call.getArgument(1).toString());
                            return null;
                        })
                .when(inventory)
                .setItem(anyInt(), any());
        try (var items = mockStatic(LaserGunItems.class)) {
            for (LaserGun gun : LaserGun.values()) {
                var item = item(gun.id());
                items.when(() -> LaserGunItems.gunItem(any(), any(), eq(gun), any()))
                        .thenReturn(item);
            }
            var sword = item("melee");
            items.when(() -> LaserGunItems.meleeItem(any())).thenReturn(sword);
            when(area.round()).thenReturn(round);
            new LaserBoxLoadout(area, null, new NamespacedKey("test", "item")).spawn(red, true);
            items.verify(() -> LaserGunItems.syncAmmo(eq(red), any(), eq(3)));
        }
        assertEquals(
                Map.of(
                        0, "sniper",
                        2, "melee",
                        3, "rifle",
                        4, "smg",
                        5, "machine",
                        6, "shotgun"),
                slots);
        assertEquals(LaserGun.SNIPER, round.practicing(red.getUniqueId()));
    }

    private static ItemStack item(String name) {
        var item = mock(ItemStack.class);
        when(item.toString()).thenReturn(name);
        return item;
    }

    private static Player player() {
        var player = mock(Player.class);
        var world = mock(World.class);
        var inventory = mock(PlayerInventory.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getGameMode()).thenReturn(GameMode.ADVENTURE);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        return player;
    }
}
