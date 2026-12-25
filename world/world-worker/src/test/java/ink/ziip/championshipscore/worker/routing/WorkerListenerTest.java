package ink.ziip.championshipscore.worker.routing;

import static ink.ziip.championshipscore.worker.support.TestObjects.*;

import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.worker.session.WorkerMatchRegistry;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;

import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

class WorkerListenerTest {
    @Test
    void bingoFriendlyFireExcludesSelfAndOtherGameRules() throws Exception {
        var registry = mock(WorkerMatchRegistry.class);
        var listener = allocate(WorkerListener.class);
        set(listener, "registry", registry);
        var victim = mock(Player.class);
        var attacker = mock(Player.class);
        var id = UUID.randomUUID();
        when(victim.getUniqueId()).thenReturn(id);
        when(attacker.getUniqueId()).thenReturn(UUID.randomUUID());
        var event = mock(EntityDamageByEntityEvent.class);
        when(event.getEntity()).thenReturn(victim);
        when(event.getDamager()).thenReturn(attacker);
        when(registry.isRunningPlayer(id)).thenReturn(true);
        when(registry.sameTeam(any(), eq(id))).thenReturn(true);
        listener.onDamage(event);
        verify(event, never()).setCancelled(true);
        when(registry.bingo(id)).thenReturn(mock(WorkerMatchSession.class));
        when(event.getDamager()).thenReturn(victim);
        listener.onDamage(event);
        verify(event, never()).setCancelled(true);
        when(event.getDamager()).thenReturn(attacker);
        listener.onDamage(event);
        verify(event).setCancelled(true);
    }

    @Test
    void splashUsesIntensityEvenWithAnImmutableAffectedList() throws Exception {
        var registry = mock(WorkerMatchRegistry.class);
        var listener = allocate(WorkerListener.class);
        set(listener, "registry", registry);
        var thrower = mock(Player.class);
        var victim = mock(Player.class);
        var source = UUID.randomUUID();
        var id = UUID.randomUUID();
        when(thrower.getUniqueId()).thenReturn(source);
        when(victim.getUniqueId()).thenReturn(id);
        when(registry.isRunningPlayer(source)).thenReturn(true);
        when(registry.sameTeam(source, id)).thenReturn(true);
        var splash = mock(PotionSplashEvent.class, RETURNS_DEEP_STUBS);
        when(splash.getPotion().getShooter()).thenReturn(thrower);
        doReturn(List.of(thrower, victim)).when(splash).getAffectedEntities();
        listener.onPotionSplash(splash);
        verify(splash).setIntensity(victim, 0.0);
        verify(splash, never()).setIntensity(thrower, 0.0);
    }
}
