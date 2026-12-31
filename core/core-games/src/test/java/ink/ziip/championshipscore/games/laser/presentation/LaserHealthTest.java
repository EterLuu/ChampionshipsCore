package ink.ziip.championshipscore.games.laser.presentation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;

import ink.ziip.championshipscore.core.game.event.EventScope;

import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

class LaserHealthTest {
    private final LaserHealth health = new LaserHealth();
    private final Player player = mock(Player.class);

    @Test
    void fallingHealthReachesTheClientsMetadataBeforeTheNativeHealthUpdate() {
        var max = mock(AttributeInstance.class);
        when(player.getAttribute(Attribute.MAX_HEALTH)).thenReturn(max);
        when(max.getValue()).thenReturn(40.0);
        when(player.getHealth()).thenReturn(40.0, 24.0, 1.0, 1.0);
        when(player.isHealthScaled()).thenReturn(true);
        when(player.getHealthScale()).thenReturn(20.0);
        when(player.getEntityId()).thenReturn(42);
        var visible = new ArrayList<Float>();
        try (var pe = mockStatic(PacketEvents.class);
                var packets =
                        mockConstruction(
                                WrapperPlayServerEntityMetadata.class,
                                (packet, context) -> {
                                    assertEquals(42, context.arguments().getFirst());
                                    var data =
                                            (EntityData<?>)
                                                    ((List<?>) context.arguments().get(1))
                                                            .getFirst();
                                    assertEquals(9, data.getIndex());
                                    visible.add((Float) data.getValue());
                                })) {
            var api = mock(PacketEventsAPI.class, RETURNS_DEEP_STUBS);
            pe.when(PacketEvents::getAPI).thenReturn(api);
            when(api.getSettings().getResourceProvider())
                    .thenReturn(PacketEvents.class.getClassLoader()::getResourceAsStream);
            var manager = api.getPlayerManager();
            health.sync(player, 60);
            health.sync(player, 0.1);
            health.sync(player, 0);
            health.sync(player, 100);
            assertEquals(List.of(12F, 0.5F), visible);
            var order = inOrder(player, manager);
            order.verify(player).setLevel(60);
            order.verify(player).setExp(0.6F);
            order.verify(manager).sendPacket(player, packets.constructed().getFirst());
            order.verify(player).setHealth(24);
            order.verify(player).setLevel(1);
            order.verify(manager).sendPacket(player, packets.constructed().getLast());
            order.verify(player).setHealth(1);
            order.verify(player).setLevel(0);
            order.verify(player).setExp(0F);
            order.verify(player).setHealth(40);
            verify(player, never()).setHealth(doubleThat(value -> value <= 0));
            verify(player, never()).playHurtAnimation(anyFloat());
        }
    }

    @Test
    void eliminationStopsAtHalfAHeartAndOnlyWoundedParticipantsLoseRegeneration() {
        var events = mock(EventScope.class);
        health.bind(events);
        ArgumentCaptor<Consumer<EntityRegainHealthEvent>> handler = ArgumentCaptor.captor();
        verify(events)
                .on(
                        eq(EntityRegainHealthEvent.class),
                        eq(EventPriority.HIGHEST),
                        eq(true),
                        handler.capture());
        var regain = mock(EntityRegainHealthEvent.class);
        when(regain.getEntity()).thenReturn(player);
        when(player.getHealth()).thenReturn(0.5, 1.0);
        when(player.isOnline()).thenReturn(true);
        handler.getValue().accept(regain);
        verify(regain, never()).setCancelled(true);
        health.sync(player, -50);
        verify(player).setHealth(1);
        handler.getValue().accept(regain);
        verify(regain).setCancelled(true);
        health.clear();
        handler.getValue().accept(regain);
        verify(regain, times(1)).setCancelled(true);
        verify(player).setHealth(20);
    }

    @Test
    void fractionalHealthKeepsTheExperienceRatioAndClearsOnExit() {
        when(player.getHealth()).thenReturn(1.0, 7.5);
        health.sync(player, 37.5);
        verify(player).setLevel(38);
        verify(player).setExp(0.375F);
        verify(player).setHealth(7.5);
        health.clear(player);
        health.clear(player);
        verify(player).setHealth(20);
    }

    @Test
    void neverRevivesANativelyDeadPlayer() {
        when(player.getHealth()).thenReturn(0.0);
        health.sync(player, 100);
        verify(player, never()).setHealth(anyDouble());
    }
}
