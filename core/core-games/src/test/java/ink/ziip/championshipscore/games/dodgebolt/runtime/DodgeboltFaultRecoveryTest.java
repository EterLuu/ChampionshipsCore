package ink.ziip.championshipscore.games.dodgebolt.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

class DodgeboltFaultRecoveryTest {
    final Player player = mock(Player.class);
    final UUID id = UUID.randomUUID();
    final ArenaSlot<?> slot = mock(ArenaSlot.class);
    final DodgeboltSession session = mock(DodgeboltSession.class, CALLS_REAL_METHODS);
    final PlayerDeathEvent event = mock(PlayerDeathEvent.class);
    final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);

    DodgeboltFaultRecoveryTest() throws Exception {
        set(session, "slot", slot);
        set(session, "plugin", plugin);
        when(player.getUniqueId()).thenReturn(id);
        when(event.getEntity()).thenReturn(player);
        doReturn(GameStageEnum.COUNTDOWN).when(session).stage();
    }

    void respawn() {
        session.handlePlayerDeath(event);
        var callback = ArgumentCaptor.forClass(Runnable.class);
        verify(slot).scheduleParticipantRespawn(eq(player), callback.capture());
        callback.getValue().run();
    }

    @Test
    void courtDeathAndPauseRecoveryGiveOnlyThisFinalistABow() throws Exception {
        var arrows = mock(DodgeboltArrows.class);
        set(session, "arrows", arrows);
        doReturn(true).when(session).isAlive(player);
        doReturn(true).when(session).teleportParticipant(player);
        var court = new Location(null, 1, 2, 3);
        when(player.getLocation()).thenReturn(court);
        doReturn(true).when(session).inside(court);
        doReturn(true).when(session).inOwnArea(player, court);
        when(player.teleport(court)).thenReturn(true);
        respawn();
        verify(session).teleportParticipant(player);
        doReturn(GameStageEnum.PROGRESS).when(session).stage();
        set(session, "paused", true);
        var saved = new Location(null, 1, 2, 3);
        set(session, "pauseLocations", Map.of(id, saved));
        clearInvocations(slot);
        respawn();
        verify(player).teleport(saved);
        verify(arrows, times(2)).giveBow(player);
        verify(player, times(2)).setGameMode(GameMode.SURVIVAL);
    }
}
