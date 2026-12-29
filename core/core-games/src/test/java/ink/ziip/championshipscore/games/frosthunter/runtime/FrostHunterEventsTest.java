package ink.ziip.championshipscore.games.frosthunter.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.games.frosthunter.runtime.FrostHunterSessionTest.Match;
import ink.ziip.championshipscore.support.MessageConfigurations;

import org.bukkit.*;
import org.bukkit.event.Event;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@ExtendWith(ConfigurationStateExtension.class)
class FrostHunterEventsTest {
    @BeforeEach
    void messages() throws Exception {
        MessageConfigurations.defaults();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void progressProtectsInventoryArmourHungerAndTerrainInPeaceAndHunt(boolean hunting)
            throws Exception {
        try (var match = new Match(2, 1)) {
            if (hunting) match.hunt();
            var player = match.player(0);
            var events = match.events;
            var damage = mock(EntityDamageEvent.class);
            when(damage.getEntity()).thenReturn(player);
            for (var cause :
                    new EntityDamageEvent.DamageCause[] {
                        EntityDamageEvent.DamageCause.FALL,
                        EntityDamageEvent.DamageCause.SUFFOCATION,
                        EntityDamageEvent.DamageCause.PROJECTILE,
                        EntityDamageEvent.DamageCause.FREEZE
                    }) {
                when(damage.getCause()).thenReturn(cause);
                events.damage(damage);
            }
            verify(damage, times(4)).setCancelled(true);
            var food = mock(FoodLevelChangeEvent.class);
            when(food.getEntity()).thenReturn(player);
            events.hunger(food);
            verify(food).setCancelled(true);
            var click = mock(InventoryClickEvent.class);
            when(click.getWhoClicked()).thenReturn(player);
            when(click.getSlotType()).thenReturn(InventoryType.SlotType.ARMOR);
            events.click(click);
            verify(click).setCancelled(true);
            var drag = mock(InventoryDragEvent.class);
            when(drag.getWhoClicked()).thenReturn(player);
            events.drag(drag);
            verify(drag).setCancelled(true);
            var container = mock(InventoryOpenEvent.class);
            when(container.getPlayer()).thenReturn(player);
            events.open(container);
            verify(container).setCancelled(true);
            var swap = mock(PlayerSwapHandItemsEvent.class);
            when(swap.getPlayer()).thenReturn(player);
            events.swap(swap);
            verify(swap).setCancelled(true);
            var drop = mock(PlayerDropItemEvent.class);
            when(drop.getPlayer()).thenReturn(player);
            events.drop(drop);
            verify(drop).setCancelled(true);
            var place = mock(BlockPlaceEvent.class);
            when(place.getPlayer()).thenReturn(player);
            events.place(place);
            verify(place).setCancelled(true);
            var destroy = mock(BlockBreakEvent.class);
            when(destroy.getPlayer()).thenReturn(player);
            events.destroy(destroy);
            verify(destroy).setCancelled(true);
            var door = mock(PlayerInteractEvent.class);
            when(door.getPlayer()).thenReturn(player);
            when(door.getAction()).thenReturn(Action.RIGHT_CLICK_BLOCK);
            when(door.getHand()).thenReturn(EquipmentSlot.HAND);
            when(door.getMaterial()).thenReturn(Material.BOW);
            events.interact(door);
            verify(door).setUseInteractedBlock(Event.Result.DENY);
            verify(door, times(hunting ? 0 : 1)).setUseItemInHand(Event.Result.DENY);
            when(door.getHand()).thenReturn(EquipmentSlot.OFF_HAND);
            events.interact(door);
            verify(door, times(hunting ? 1 : 2)).setUseItemInHand(Event.Result.DENY);
        }
    }

    @Test
    void frozenClampAllowsFallingAndLookingButPreventsJumpingAndUsingBow() throws Exception {
        try (var m = new Match(2, 1)) {
            var p = m.player(0);
            m.hunt().coldFreeze(p.getUniqueId());
            verify(m.shoot(p, null)).setCancelled(true);
            var from = new Location(m.world, 3, 62, 5);
            for (double y : new double[] {59, 62, 63}) {
                var move = new PlayerMoveEvent(p, from, new Location(m.world, 7, y, 6, 35, -10));
                m.events.move(move);
                assertEquals(new Location(m.world, 3, Math.min(62, y), 5, 35, -10), move.getTo());
            }
            var to = new Location(m.world, 32, 70, 28);
            var teleport = new PlayerTeleportEvent(p, from, to);
            m.events.move(teleport);
            assertEquals(to, teleport.getTo());
        }
    }

    @Test
    void firstTerrainCollisionConsumesArrowAndAStaleConnectionCannotAct() throws Exception {
        try (var m = new Match(2, 1)) {
            var round = m.hunt();
            var p = m.player(0);
            var victim = m.player(1);
            var shot = m.shoot(p, null);
            var arrow = (org.bukkit.entity.Arrow) shot.getProjectile();
            var hit = mock(ProjectileHitEvent.class);
            when(hit.getEntity()).thenReturn(arrow);
            m.events.hit(hit);
            when(hit.getHitEntity()).thenReturn(victim);
            m.events.hit(hit);
            verify(arrow).remove();
            assertFalse(round.frozen(victim.getUniqueId()));
            var reconnect = mock(org.bukkit.entity.Player.class);
            var id = p.getUniqueId();
            when(reconnect.getUniqueId()).thenReturn(id);
            when(m.slot.isGameplayParticipant(p)).thenReturn(true);
            m.online.put(p.getUniqueId(), reconnect);
            assertFalse(m.session.member(p));
        }
    }
}
